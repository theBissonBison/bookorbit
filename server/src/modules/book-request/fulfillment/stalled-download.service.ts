import { Injectable, Logger } from '@nestjs/common';
import { ACTIVE_BOOK_REQUEST_DOWNLOAD_STATUSES, isGrabbableBookRequestStatus } from '@bookorbit/types';

import { sanitizeLogValue } from '../../../common/utils/log-sanitize.utils';
import type { BookRequestDownloadRow } from '../../../db/schema';
import type { ReleaseMediaKind } from '../../scanner/lib/release-plan';
import { BOOK_REQUEST_DOWNLOAD_QUEUED, BookRequestEventsService } from '../book-request-events.service';
import { BookRequestGateway } from '../book-request.gateway';
import { BookRequestRepository } from '../book-request.repository';
import type { DownloadClientAdapter, DownloadClientFile, DownloadStatus, ResolvedClientConfig } from '../download-clients/download-client-adapter';
import { DownloadClientConfigService } from '../download-clients/download-client-config.service';
import { DownloadClientRegistry } from '../download-clients/download-client-registry';
import { BookRequestDownloadRepository, type GivenUpAttempt } from './book-request-download.repository';
import { DownloadRemovalService } from './download-removal.service';
import { RequestConfirmationService } from './request-confirmation.service';
import { RequestFulfillmentService } from './request-fulfillment.service';
import { assessStalledFiles, lastMovedAt, STALLED_SETTLED_FAILURE_CODE, unusablePaths } from './stalled-download';

/** A client that is down says nothing about its torrents, so nothing is decided about them for this long after a stall. */
const SILENT_CLIENT_PATIENCE_MS = 72 * 60 * 60 * 1000;
const GIVEN_UP_LIMIT = 100;
const NO_PROGRESS = 'The download made no progress for 24 hours';
const NAMED_EXTRAS = 3;

/**
 * Decides about a torrent that has stood still for a day. Either the book itself has arrived and
 * only things beside it are missing, and then it is finished without those. Or part of the book is
 * missing, and then the attempt fails and another torrent is looked for.
 *
 * A torrent that was given up stays in its client meanwhile: whoever had the missing part may come
 * back before anything else is found, and what is there is worth more than starting over.
 */
@Injectable()
export class StalledDownloadService {
  private readonly logger = new Logger(StalledDownloadService.name);

  constructor(
    private readonly downloads: BookRequestDownloadRepository,
    private readonly requests: BookRequestRepository,
    private readonly clients: DownloadClientConfigService,
    private readonly registry: DownloadClientRegistry,
    private readonly fulfillment: RequestFulfillmentService,
    private readonly removal: DownloadRemovalService,
    private readonly confirmation: RequestConfirmationService,
    private readonly gateway: BookRequestGateway,
    private readonly events: BookRequestEventsService,
  ) {}

  /** For a torrent without progress for as long as the watchdog allows. */
  async settle(download: BookRequestDownloadRow): Promise<void> {
    const { clientKey, downloadClientId } = download;
    if (clientKey === null || downloadClientId === null) return this.giveUp(download, NO_PROGRESS);

    let files: DownloadClientFile[] | null | undefined;
    let status: DownloadStatus | undefined;
    try {
      const { adapter, config } = await this.client(downloadClientId);
      [status] = await adapter.status([clientKey], config);
      // Finished, moving again, at work or gone: the next poll deals with all of that.
      if (!status || status.state === 'completed' || status.busy || status.downloadedBytes > download.downloadedBytes) return;
      files = await adapter.files?.(clientKey, config);
    } catch (error) {
      if (Date.now() - lastMovedAt(download).getTime() >= SILENT_CLIENT_PATIENCE_MS) return this.giveUp(download, NO_PROGRESS);
      this.logger.warn(
        `[book_request.stalled] [fail] requestId=${download.requestId} downloadId=${download.id} clientId=${downloadClientId} error="${messageOf(error)}" - the client did not say what has arrived, asking again later`,
      );
      return;
    }
    if (!files) return this.giveUp(download, NO_PROGRESS);

    const verdict = await this.assess(download, files);
    if (verdict.kind === 'extras_missing') {
      if (await this.finishWithout(download, verdict.extras)) return;
      return this.giveUp(download, NO_PROGRESS);
    }
    if (verdict.kind === 'whole') return this.giveUp(download, NO_PROGRESS);
    if (verdict.files === 0 || status.downloadedBytes === 0) return this.giveUp(download, 'Nothing arrived for 24 hours');
    return this.giveUp(
      download,
      verdict.files === 1
        ? 'Nothing new arrived for 24 hours, and part of the book is missing'
        : `Nothing new arrived for 24 hours, and ${verdict.missing} of the ${verdict.files} files of the book ${verdict.missing === 1 ? 'is' : 'are'} incomplete`,
    );
  }

  /**
   * Looks after the torrents that were given up: one that is finished after all is used if the
   * request still needs it, and one whose request has been served or cancelled is taken out of its
   * client, because nobody would ever finish or use it.
   */
  async followGivenUp(): Promise<void> {
    const attempts = await this.downloads.findGivenUp(GIVEN_UP_LIMIT);
    const byClient = new Map<number, GivenUpAttempt[]>();
    for (const attempt of attempts) {
      const clientId = attempt.download.downloadClientId!;
      byClient.set(clientId, [...(byClient.get(clientId) ?? []), attempt]);
    }
    for (const [clientId, group] of byClient) {
      try {
        const { adapter, config } = await this.client(clientId);
        const statuses = await adapter.status(
          group.map(({ download }) => download.clientKey!),
          config,
        );
        const byKey = new Map(statuses.map((status) => [status.clientKey.toLowerCase(), status]));
        for (const attempt of group) await this.followOne(attempt, byKey.get(attempt.download.clientKey!.toLowerCase()), adapter, config);
      } catch (error) {
        this.logger.warn(`[book_request.stalled_follow] [fail] clientId=${clientId} error="${messageOf(error)}" - looking again later`);
      }
    }
  }

  /** What an import has to leave alone in a torrent that was finished without some of its files, relative to its folder. */
  async unusableFiles(download: BookRequestDownloadRow): Promise<Set<string>> {
    if (download.clientKey === null || download.downloadClientId === null) return new Set();
    const { adapter, config } = await this.client(download.downloadClientId);
    const files = await adapter.files?.(download.clientKey, config);
    return files ? unusablePaths(files) : new Set();
  }

  private async followOne(
    { download, requestStatus }: GivenUpAttempt,
    status: DownloadStatus | undefined,
    adapter: DownloadClientAdapter,
    config: ResolvedClientConfig,
  ): Promise<void> {
    if (!status) return this.close(download, 'gone from its client');

    if (requestStatus === 'available' || requestStatus === 'cancelled' || requestStatus === 'rejected') {
      // What is complete goes on seeding, like any other finished torrent.
      if (status.state === 'completed' || (await this.usedElsewhere(download))) return this.close(download, 'left in its client');
      if ((await this.removal.detachAttempt(download, true)) === null) await this.close(download, 'removed from its client');
      return;
    }
    if (!isGrabbableBookRequestStatus(requestStatus)) return;

    if (status.state === 'completed') {
      if (!(await this.confirmation.stillWanted(download))) return this.close(download, 'for another edition than the one wanted now');
      return this.useAfterAll(download, status);
    }
    if (status.busy || status.downloadedBytes <= download.downloadedBytes) return;
    // Something has arrived since. It may have been the last of the book.
    const files = await adapter.files?.(download.clientKey!, config);
    if (files) {
      const verdict = await this.assess(download, files);
      if (verdict.kind === 'extras_missing') await this.finishWithout(download, verdict.extras);
    }
    await this.downloads.updateIf(download.id, ['failed'], { downloadedBytes: status.downloadedBytes });
  }

  private async assess(download: BookRequestDownloadRow, files: DownloadClientFile[]) {
    const mediaKind = (await this.requests.findById(download.requestId))?.request.mediaKind ?? 'ebook';
    return assessStalledFiles(files, mediaKind as ReleaseMediaKind, (units) => this.confirmation.chooseUnit(download, units));
  }

  /** The client then finds that it has everything, moves the files into place, and the import follows as for any other torrent. */
  private async finishWithout(download: BookRequestDownloadRow, extras: DownloadClientFile[]): Promise<boolean> {
    const { adapter, config } = await this.client(download.downloadClientId!);
    if (!adapter.leaveOut) return false;
    await adapter.leaveOut(
      download.clientKey!,
      extras.map((file) => file.index),
      config,
    );
    const names = extras.slice(0, NAMED_EXTRAS).map((file) => file.path.split('/').at(-1));
    const more = extras.length - names.length;
    const note = `The download stalled, but the book itself had arrived. Left out: ${names.join(', ')}${more > 0 ? ` and ${more} more` : ''}.`;
    // The time starts over, so a client that needs a moment to put the files in place gets it.
    const active = await this.downloads.updateIf(download.id, ACTIVE_BOOK_REQUEST_DOWNLOAD_STATUSES, {
      lastProgressAt: new Date(),
      errorMessage: note,
    });
    if (active) await this.confirmation.explain(download, note);
    this.gateway.emitChanged();
    this.logger.log(
      `[book_request.stalled] [end] requestId=${download.requestId} downloadId=${download.id} leftOut=${extras.length} - the book is complete, finishing the torrent without the rest`,
    );
    return true;
  }

  private async giveUp(download: BookRequestDownloadRow, reason: string): Promise<void> {
    await this.fulfillment.giveUpStalled(download, reason);
  }

  private async useAfterAll(download: BookRequestDownloadRow, status: DownloadStatus): Promise<void> {
    // Not `completed` yet: the poll finds that out by itself, and does everything that belongs to it.
    const adopted = await this.downloads.adoptFailedAttempt(download.id, download.downloadClientId!, download.clientKey!, {
      status: 'downloading',
      progressPercent: status.progressPercent,
      downloadedBytes: status.downloadedBytes,
      totalBytes: status.totalBytes,
      contentPath: status.contentPath,
      lastProgressAt: new Date(),
    });
    if (!adopted) return;
    await this.confirmation.revived(adopted);
    this.gateway.emitChanged();
    this.events.emit(BOOK_REQUEST_DOWNLOAD_QUEUED, adopted.id);
    this.logger.log(
      `[book_request.stalled_follow] [end] requestId=${download.requestId} downloadId=${download.id} - the torrent that was given up is finished after all, using it`,
    );
  }

  private async usedElsewhere(download: BookRequestDownloadRow): Promise<boolean> {
    const tracked = await this.downloads.findTrackedForClientKeys(download.downloadClientId!, [download.clientKey!]);
    return tracked.some((row) => row.download.id !== download.id && row.download.status !== 'failed');
  }

  private async close(download: BookRequestDownloadRow, what: string): Promise<void> {
    await this.downloads.updateIf(download.id, ['failed'], { failureCode: STALLED_SETTLED_FAILURE_CODE });
    this.logger.log(`[book_request.stalled_follow] [end] requestId=${download.requestId} downloadId=${download.id} - given up torrent ${what}`);
  }

  private async client(id: number): Promise<{ adapter: DownloadClientAdapter; config: ResolvedClientConfig }> {
    const config = await this.clients.resolveConfig(id);
    return { adapter: this.registry.require(config.adapterType), config };
  }
}

function messageOf(error: unknown): string {
  return sanitizeLogValue(error instanceof Error ? error.message : String(error));
}
