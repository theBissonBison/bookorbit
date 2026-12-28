import { BadRequestException } from '@nestjs/common';

import { safeFetch } from '../../common/utils/safe-fetch';
import { PushSender } from './push.sender';

vi.mock('../../common/utils/safe-fetch', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../common/utils/safe-fetch')>()),
  safeFetch: vi.fn(),
}));

const fetchMock = vi.mocked(safeFetch);
const ENDPOINT = 'https://push.example/send/secret';
const answer =
  (status: number, headers: Record<string, string> = {}) =>
  () =>
    Promise.resolve(new Response(null, { status, headers }));

async function deliver(sender = new PushSender({ allowPrivate: false }), endpoint = ENDPOINT) {
  const delivery = sender.deliver(endpoint, { TTL: '60' }, Buffer.from('body'));
  await vi.runAllTimersAsync();
  return delivery;
}

describe('PushSender', () => {
  beforeEach(() => {
    vi.useFakeTimers();
    fetchMock.mockReset();
  });
  afterEach(() => vi.useRealTimers());

  it('posts once, to the address that was checked, without following redirects', async () => {
    fetchMock.mockImplementation(answer(201));
    await expect(deliver()).resolves.toEqual({ outcome: 'sent', detail: '201' });
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init, options] = fetchMock.mock.calls[0];
    expect(url).toBe(ENDPOINT);
    expect(init).toMatchObject({ method: 'POST', headers: { TTL: '60' } });
    expect(options).toEqual({ allowPrivate: false, blockLinkLocal: true, pinResolvedAddress: true });
  });

  it.each([404, 410])('reports a device that no longer exists on %i', async (status) => {
    fetchMock.mockImplementation(answer(status));
    await expect(deliver()).resolves.toEqual({ outcome: 'gone', detail: String(status) });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it.each([301, 400, 403, 413])('does not repeat a message refused with %i', async (status) => {
    fetchMock.mockImplementation(answer(status, { location: 'http://127.0.0.1/' }));
    await expect(deliver()).resolves.toEqual({ outcome: 'failed', detail: String(status) });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('tries a busy service twice more', async () => {
    fetchMock.mockImplementationOnce(answer(503)).mockImplementationOnce(answer(429)).mockImplementationOnce(answer(201));
    await expect(deliver()).resolves.toMatchObject({ outcome: 'sent' });

    fetchMock.mockReset();
    fetchMock.mockImplementation(answer(503));
    await expect(deliver()).resolves.toEqual({ outcome: 'failed', detail: '503' });
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });

  it('waits as long as a short Retry-After asks', async () => {
    fetchMock.mockImplementationOnce(answer(429, { 'retry-after': '7' })).mockImplementationOnce(answer(201));
    const delivery = new PushSender({ allowPrivate: false }).deliver(ENDPOINT, {}, Buffer.from('body'));
    await vi.advanceTimersByTimeAsync(6_900);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    await vi.advanceTimersByTimeAsync(200);
    await expect(delivery).resolves.toMatchObject({ outcome: 'sent' });
  });

  it('gives up at once when Retry-After is long', async () => {
    fetchMock.mockImplementation(answer(429, { 'retry-after': '3600' }));
    await expect(deliver()).resolves.toEqual({ outcome: 'failed', detail: '429' });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('repeats after a network fault but not after a refused address, and never names the endpoint', async () => {
    const fault = Object.assign(new TypeError(`fetch failed ${ENDPOINT}`), { cause: { code: 'ECONNRESET' } });
    fetchMock.mockRejectedValueOnce(fault).mockImplementationOnce(answer(201));
    await expect(deliver()).resolves.toMatchObject({ outcome: 'sent' });

    fetchMock.mockReset();
    fetchMock.mockRejectedValue(fault);
    await expect(deliver()).resolves.toEqual({ outcome: 'failed', detail: 'ECONNRESET' });

    fetchMock.mockReset();
    fetchMock.mockRejectedValue(new BadRequestException('URL resolves to a private or local address'));
    await expect(deliver()).resolves.toMatchObject({ outcome: 'failed' });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('sends plain http only where private addresses are allowed', async () => {
    fetchMock.mockImplementation(answer(200));
    await expect(deliver(undefined, 'http://ntfy.example/up')).resolves.toEqual({ outcome: 'failed', detail: 'not https' });
    expect(fetchMock).not.toHaveBeenCalled();
    await expect(deliver(new PushSender({ allowPrivate: true }), 'http://ntfy.example/up')).resolves.toMatchObject({ outcome: 'sent' });
  });
});
