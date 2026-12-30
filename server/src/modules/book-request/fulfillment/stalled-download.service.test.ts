import type { BookRequestStatus } from '@bookorbit/types';

import type { BookRequestDownloadRow } from '../../../db/schema';
import { BOOK_REQUEST_DOWNLOAD_QUEUED, BookRequestEventsService } from '../book-request-events.service';
import type { DownloadClientFile, DownloadStatus } from '../download-clients/download-client-adapter';
import { RequestConfirmationService, type RequestConfirmationHandler } from './request-confirmation.service';
import { StalledDownloadService } from './stalled-download.service';

const HASH = 'a'.repeat(40);
const HOUR = 60 * 60 * 1000;

const attempt = (overrides: Partial<BookRequestDownloadRow> = {}): BookRequestDownloadRow =>
  ({
    id: 11,
    requestId: 7,
    downloadClientId: 4,
    clientKey: HASH,
    source: 'magnet',
    status: 'downloading',
    downloadedBytes: 998,
    lastProgressAt: new Date(Date.now() - 25 * HOUR),
    ...overrides,
  }) as BookRequestDownloadRow;
const status = (overrides: Partial<DownloadStatus> = {}): DownloadStatus => ({
  clientKey: HASH,
  state: 'downloading',
  progressPercent: 100,
  downloadedBytes: 998,
  totalBytes: 1000,
  contentPath: '/incomplete/Book',
  ...overrides,
});
const file = (index: number, path: string, complete: boolean): DownloadClientFile => ({ index, path, sizeBytes: 100, wanted: true, complete });
const WITHOUT_COVER = [file(0, 'Book/01.mp3', true), file(1, 'Book/02.mp3', true), file(2, 'Book/cover.jpg', false)];
const WITHOUT_PART = [file(0, 'Book/01.mp3', true), file(1, 'Book/02.mp3', false), file(2, 'Book/cover.jpg', false)];

function make(
  options: {
    status?: DownloadStatus | null;
    files?: DownloadClientFile[] | null;
    /** A client that can't say what has arrived. */
    blind?: boolean;
    down?: boolean;
    givenUp?: Array<{ download: BookRequestDownloadRow; requestStatus: BookRequestStatus }>;
    tracked?: BookRequestDownloadRow[];
    refusesRemoval?: boolean;
    adoptable?: boolean;
    handler?: Partial<RequestConfirmationHandler>;
  } = {},
) {
  const downloads = {
    updateIf: vi.fn((id: number, _from: readonly string[], patch: object) => Promise.resolve({ id, ...patch })),
    findGivenUp: vi.fn().mockResolvedValue(options.givenUp ?? []),
    findTrackedForClientKeys: vi.fn().mockResolvedValue((options.tracked ?? []).map((download) => ({ download }))),
    adoptFailedAttempt: vi.fn((id: number) => Promise.resolve(options.adoptable === false ? undefined : attempt({ id }))),
  };
  const adapter = {
    status: options.down
      ? vi.fn().mockRejectedValue(new Error('connection refused'))
      : vi.fn().mockResolvedValue(options.status === null ? [] : [options.status ?? status()]),
    ...(options.blind
      ? {}
      : {
          files: vi.fn().mockResolvedValue(options.files === undefined ? WITHOUT_COVER : options.files),
          leaveOut: vi.fn().mockResolvedValue(undefined),
        }),
  };
  const fulfillment = { giveUpStalled: vi.fn().mockResolvedValue(undefined) };
  const removal = { detachAttempt: vi.fn().mockResolvedValue(options.refusesRemoval ? 'the client is down' : null) };
  const gateway = { emitChanged: vi.fn() };
  const events = new BookRequestEventsService();
  const woken = vi.fn();
  events.on(BOOK_REQUEST_DOWNLOAD_QUEUED, woken);
  const handler = {
    chooseUnit: vi.fn().mockResolvedValue(null),
    explain: vi.fn().mockResolvedValue(undefined),
    stillWanted: vi.fn().mockResolvedValue(true),
    revived: vi.fn().mockResolvedValue(undefined),
    ...options.handler,
  };
  const confirmation = new RequestConfirmationService();
  confirmation.register(handler as never);

  const service = new StalledDownloadService(
    downloads as never,
    { findById: vi.fn().mockResolvedValue({ request: { id: 7, mediaKind: 'audiobook' } }) } as never,
    { resolveConfig: vi.fn().mockResolvedValue({ id: 4, adapterType: 'qbittorrent' }) } as never,
    { require: vi.fn().mockReturnValue(adapter) } as never,
    fulfillment as never,
    removal as never,
    confirmation,
    gateway as never,
    events,
  );
  return { service, downloads, adapter, fulfillment, removal, gateway, handler, woken };
}

describe('a torrent that has stood still for a day', () => {
  it('is finished without the extras when the book itself has arrived', async () => {
    const { service, adapter, downloads, fulfillment, handler, gateway } = make();

    await service.settle(attempt());

    expect(adapter.leaveOut).toHaveBeenCalledWith(HASH, [2], expect.anything());
    expect(fulfillment.giveUpStalled).not.toHaveBeenCalled();
    const note = 'The download stalled, but the book itself had arrived. Left out: cover.jpg.';
    // The clock starts over, so that a client still moving the files is not judged again at once.
    expect(downloads.updateIf).toHaveBeenCalledWith(11, ['queued', 'downloading'], { lastProgressAt: expect.any(Date), errorMessage: note });
    expect(handler.explain).toHaveBeenCalledWith(expect.objectContaining({ id: 11 }), note);
    expect(gateway.emitChanged).toHaveBeenCalled();
  });

  it('is given up when part of the book is missing, and says how much', async () => {
    const { service, adapter, fulfillment } = make({ files: WITHOUT_PART });

    await service.settle(attempt());

    expect(adapter.leaveOut).not.toHaveBeenCalled();
    expect(fulfillment.giveUpStalled).toHaveBeenCalledWith(
      expect.objectContaining({ id: 11 }),
      'Nothing new arrived for 24 hours, and 1 of the 2 files of the book is incomplete',
    );
  });

  it.each([
    [
      'nothing arrived at all',
      { files: [], status: status({ downloadedBytes: 0 }) },
      attempt({ downloadedBytes: 0 }),
      'Nothing arrived for 24 hours',
    ],
    [
      'its only file is incomplete',
      { files: [file(0, 'Book.m4b', false)] },
      attempt(),
      'Nothing new arrived for 24 hours, and part of the book is missing',
    ],
    ['its client cannot say what arrived', { blind: true }, attempt(), 'The download made no progress for 24 hours'],
    [
      'its client has everything and still does not finish',
      { files: WITHOUT_COVER.slice(0, 2) },
      attempt(),
      'The download made no progress for 24 hours',
    ],
    ['its client was removed', {}, attempt({ downloadClientId: null }), 'The download made no progress for 24 hours'],
  ])('is given up when %s', async (_why, options, download, reason) => {
    const { service, fulfillment } = make(options);
    await service.settle(download);
    expect(fulfillment.giveUpStalled).toHaveBeenCalledWith(download, reason);
  });

  it.each([
    ['finished meanwhile', status({ state: 'completed' })],
    ['moved again meanwhile', status({ downloadedBytes: 999 })],
    ['is being checked or moved', status({ busy: true })],
    ['is gone from its client', null],
  ])('is left to the next poll when it %s', async (_what, now) => {
    const { service, adapter, fulfillment } = make({ status: now, files: WITHOUT_PART });
    await service.settle(attempt());
    expect(fulfillment.giveUpStalled).not.toHaveBeenCalled();
    expect(adapter.leaveOut).not.toHaveBeenCalled();
  });

  it('waits for a client that does not answer, though not forever', async () => {
    const { service, fulfillment } = make({ down: true });
    await service.settle(attempt());
    expect(fulfillment.giveUpStalled).not.toHaveBeenCalled();
    await service.settle(attempt({ lastProgressAt: new Date(Date.now() - 73 * HOUR) }));
    expect(fulfillment.giveUpStalled).toHaveBeenCalledTimes(1);
  });
});

describe('a torrent that was given up', () => {
  const givenUp = (requestStatus: BookRequestStatus) => [{ download: attempt({ status: 'failed', failureCode: 'stalled' }), requestStatus }];
  const settled = [11, ['failed'], { failureCode: 'stalled_settled' }];

  it.each(['searching', 'approved', 'failed'] as const)(
    'is used after all when it is finished while the request is still %s',
    async (requestStatus) => {
      const { service, downloads, handler, woken, gateway } = make({ givenUp: givenUp(requestStatus), status: status({ state: 'completed' }) });

      await service.followGivenUp();

      expect(downloads.adoptFailedAttempt).toHaveBeenCalledWith(11, 4, HASH, expect.objectContaining({ status: 'downloading' }));
      expect(handler.revived).toHaveBeenCalledWith(expect.objectContaining({ id: 11 }));
      expect(woken).toHaveBeenCalledWith(11);
      expect(gateway.emitChanged).toHaveBeenCalled();
    },
  );

  it('is left alone while another download runs, and while nothing about it changes', async () => {
    const busy = make({ givenUp: givenUp('downloading'), status: status({ state: 'completed' }) });
    await busy.service.followGivenUp();
    const still = make({ givenUp: givenUp('searching') });
    await still.service.followGivenUp();
    for (const { downloads, removal, adapter } of [busy, still]) {
      expect(downloads.adoptFailedAttempt).not.toHaveBeenCalled();
      expect(downloads.updateIf).not.toHaveBeenCalled();
      expect(removal.detachAttempt).not.toHaveBeenCalled();
      expect(adapter.leaveOut).not.toHaveBeenCalled();
    }
  });

  it('is finished without the extras once the rest of the book has come in', async () => {
    const { service, adapter, downloads, handler } = make({ givenUp: givenUp('searching'), status: status({ downloadedBytes: 999 }) });
    await service.followGivenUp();
    expect(adapter.leaveOut).toHaveBeenCalledWith(HASH, [2], expect.anything());
    expect(downloads.updateIf).toHaveBeenLastCalledWith(11, ['failed'], { downloadedBytes: 999 });
    expect(handler.chooseUnit).not.toHaveBeenCalled();
  });

  it('does not come back for an order that is for another edition now', async () => {
    const { service, downloads } = make({
      givenUp: givenUp('approved'),
      status: status({ state: 'completed' }),
      handler: { stillWanted: vi.fn().mockResolvedValue(false) },
    });
    await service.followGivenUp();
    expect(downloads.adoptFailedAttempt).not.toHaveBeenCalled();
    expect(downloads.updateIf).toHaveBeenCalledWith(...settled);
  });

  it('says nothing when somebody else was faster', async () => {
    const { service, handler, woken } = make({ givenUp: givenUp('failed'), status: status({ state: 'completed' }), adoptable: false });
    await service.followGivenUp();
    expect(handler.revived).not.toHaveBeenCalled();
    expect(woken).not.toHaveBeenCalled();
  });

  it.each(['available', 'cancelled', 'rejected'] as const)(
    'is taken out of its client with its pieces once the request is %s',
    async (requestStatus) => {
      const { service, removal, downloads } = make({ givenUp: givenUp(requestStatus) });
      await service.followGivenUp();
      expect(removal.detachAttempt).toHaveBeenCalledWith(expect.objectContaining({ id: 11 }), true);
      expect(downloads.updateIf).toHaveBeenCalledWith(...settled);
    },
  );

  it('stays in its client when it is complete, or when another request uses it', async () => {
    const complete = make({ givenUp: givenUp('available'), status: status({ state: 'completed' }) });
    await complete.service.followGivenUp();
    const shared = make({ givenUp: givenUp('available'), tracked: [attempt({ id: 11, status: 'failed' }), attempt({ id: 12, status: 'imported' })] });
    await shared.service.followGivenUp();
    for (const { removal, downloads } of [complete, shared]) {
      expect(removal.detachAttempt).not.toHaveBeenCalled();
      expect(downloads.updateIf).toHaveBeenCalledWith(...settled);
    }
  });

  it('is looked at again when its client is down or refuses to remove it', async () => {
    const refusing = make({ givenUp: givenUp('available'), refusesRemoval: true });
    await refusing.service.followGivenUp();
    const down = make({ givenUp: givenUp('available'), down: true });
    await expect(down.service.followGivenUp()).resolves.toBeUndefined();
    for (const { downloads } of [refusing, down]) expect(downloads.updateIf).not.toHaveBeenCalled();
  });

  it('is forgotten once its client no longer has it', async () => {
    const { service, downloads } = make({ givenUp: givenUp('searching'), status: null });
    await service.followGivenUp();
    expect(downloads.updateIf).toHaveBeenCalledWith(...settled);
  });
});
