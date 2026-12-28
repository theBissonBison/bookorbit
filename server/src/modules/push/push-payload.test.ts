import type { EditionCompareLine, PushPayload } from '@bookorbit/types';

import { encodePushPayload, MAX_PAYLOAD_BYTES } from './push-payload';

const line = (overrides: Partial<EditionCompareLine> = {}): EditionCompareLine => ({
  field: 'title',
  verdict: 'same',
  wanted: 'Bleak House',
  found: 'Bleak House',
  ...overrides,
});

const payload = (overrides: Partial<PushPayload> = {}): PushPayload => ({
  v: 1,
  type: 'offer',
  requestId: 7,
  offerId: 'abc',
  title: 'Is this the right one?',
  text: 'Bleak House, read by Miriam Margolyes',
  kind: 'audiobook',
  compare: [line()],
  match: 92,
  ...overrides,
});

const decode = (value: PushPayload) => JSON.parse(encodePushPayload(value)) as PushPayload;

describe('encodePushPayload', () => {
  it('leaves a message that fits as it is', () => {
    expect(decode(payload())).toEqual(payload());
  });

  it('drops lines that say nothing, and an empty comparison', () => {
    const silent = line({ field: 'year', verdict: 'unknown', wanted: null, found: null });
    const half = line({ field: 'duration', verdict: 'unknown', wanted: '35 h 14 min', found: null });
    expect(decode(payload({ compare: [line(), silent, half] })).compare).toEqual([line(), half]);
    expect(decode(payload({ compare: [silent] })).compare).toBeNull();
  });

  it('shortens long texts and keeps every line and every other field', () => {
    const compare = Array.from({ length: 8 }, () => line({ wanted: 'Größe "A" '.repeat(60), found: '漢字😀'.repeat(200) }));
    const json = encodePushPayload(payload({ compare, text: 'Lange Sätze. '.repeat(400) }));

    expect(Buffer.byteLength(json)).toBeLessThanOrEqual(MAX_PAYLOAD_BYTES);
    const sent = JSON.parse(json) as PushPayload;
    expect(sent).toMatchObject({ requestId: 7, offerId: 'abc', match: 92, title: 'Is this the right one?' });
    expect(sent.compare).toHaveLength(8);
    expect(sent.compare![0].wanted).toMatch(/^Größe .*…$/);
    expect(json).not.toContain('\\ud83d"');
    expect(json).not.toContain('�');
  });

  it('gives up the comparison only when even short texts do not fit', () => {
    const compare = Array.from({ length: 60 }, () => line({ wanted: 'w'.repeat(300), found: 'f'.repeat(300) }));
    const sent = decode(payload({ compare }));
    expect(sent.compare).toBeNull();
    expect(sent.offerId).toBe('abc');
  });
});
