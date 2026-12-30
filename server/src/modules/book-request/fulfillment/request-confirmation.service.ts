import { Injectable, Logger } from '@nestjs/common';
import type { BookDockMetadata } from '@bookorbit/types';

import { sanitizeLogValue } from '../../../common/utils/log-sanitize.utils';
import type { BookRequestDownloadRow, BookRequestRow } from '../../../db/schema';
import type { ReleaseUnit } from '../../scanner/lib/release-plan';

/** The file of a confirmed release as it waits in the dock, before it is filed. */
export interface ConfirmedImportFile {
  embeddedMetadata: BookDockMetadata | null;
  selectedMetadata: BookDockMetadata | null;
  hasCover: boolean;
  /** The name of the folder the files came in, where there is one. */
  folderTitle: string | null;
}

export interface ConfirmedImport {
  /** What the book is filed with, on top of what the file and the providers say. */
  metadata: BookDockMetadata;
  /** A title of its own, for when a book with the plain one is in the way. */
  titleIfTaken: string | null;
}

/**
 * Whoever asks a person before a release is fetched. Requests under its care are searched, offered
 * and grabbed by it alone; automation and verification step aside for them.
 */
export interface RequestConfirmationHandler {
  /** Requests automation must leave alone, so they do not fill up its sweep either. */
  requestIdsInCare(): Promise<number[]>;
  /** An approval, a retry or a sweep reached this request. True when it is in care, and picked up where it waits. */
  pickUp(request: BookRequestRow): Promise<boolean>;
  /**
   * Automation is about to grab for this request. True when its owner is asked instead. `again` when
   * a release was fetched before: whoever picked that one is not in front of the picker any more.
   */
  adopt(request: BookRequestRow, again: boolean): Promise<boolean>;
  /** True when what happens after this failure is decided there. */
  downloadFailed(download: BookRequestDownloadRow): Promise<boolean>;
  /** Null for a release nobody was asked about, which is verified as ever. */
  prepareImport(download: BookRequestDownloadRow, file: ConfirmedImportFile): Promise<ConfirmedImport | null>;
  /** The primary path of the one book in a confirmed release that clearly is the wanted one. */
  chooseUnit(download: BookRequestDownloadRow, units: readonly ReleaseUnit[]): Promise<string | null>;
  /** Something the person who ordered should read about a download that goes on. */
  explain(download: BookRequestDownloadRow, note: string): Promise<void>;
  /** False when the order has been changed to something this release was not fetched for. */
  stillWanted(download: BookRequestDownloadRow): Promise<boolean>;
  /** A release that had been given up is being used after all. */
  revived(download: BookRequestDownloadRow): Promise<void>;
}

/**
 * The seam to a module that sits on top of this one, for the same reason `BookRequestEventsService`
 * is one: the pipeline must not learn who asks, and the module that asks needs the pipeline.
 *
 * With nobody registered every answer is "not mine", and requests behave as they did without it.
 */
@Injectable()
export class RequestConfirmationService {
  private readonly logger = new Logger(RequestConfirmationService.name);
  private handler: RequestConfirmationHandler | null = null;

  register(handler: RequestConfirmationHandler): void {
    this.handler = handler;
  }

  async requestIdsInCare(): Promise<number[]> {
    return (await this.handler?.requestIdsInCare()) ?? [];
  }

  async pickUp(request: BookRequestRow): Promise<boolean> {
    return (await this.handler?.pickUp(request)) ?? false;
  }

  async adopt(request: BookRequestRow, again = false): Promise<boolean> {
    return (await this.handler?.adopt(request, again)) ?? false;
  }

  async downloadFailed(download: BookRequestDownloadRow): Promise<boolean> {
    return (await this.handler?.downloadFailed(download)) ?? false;
  }

  /** A failure here falls back to the ordinary verification: the bytes are on disk, and an import must not hang on this. */
  async prepareImport(download: BookRequestDownloadRow, file: ConfirmedImportFile): Promise<ConfirmedImport | null> {
    return this.guarded(download, 'prepare_import', () => this.handler?.prepareImport(download, file));
  }

  async chooseUnit(download: BookRequestDownloadRow, units: readonly ReleaseUnit[]): Promise<string | null> {
    return this.guarded(download, 'choose_unit', () => this.handler?.chooseUnit(download, units));
  }

  async explain(download: BookRequestDownloadRow, note: string): Promise<void> {
    await this.guarded(download, 'explain', async () => (await this.handler?.explain(download, note)) ?? null);
  }

  async stillWanted(download: BookRequestDownloadRow): Promise<boolean> {
    return (await this.handler?.stillWanted(download)) ?? true;
  }

  async revived(download: BookRequestDownloadRow): Promise<void> {
    await this.guarded(download, 'revived', async () => (await this.handler?.revived(download)) ?? null);
  }

  private async guarded<T>(download: BookRequestDownloadRow, step: string, run: () => Promise<T | null> | undefined): Promise<T | null> {
    try {
      return (await run()) ?? null;
    } catch (error) {
      this.logger.warn(
        `[book_request.confirmed_import] [fail] requestId=${download.requestId} downloadId=${download.id} step=${step} errorClass=${error instanceof Error ? error.constructor.name : typeof error} error="${sanitizeLogValue(error instanceof Error ? error.message : String(error))}" - handled like a release nobody confirmed`,
      );
      return null;
    }
  }
}
