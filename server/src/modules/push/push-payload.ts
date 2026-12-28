import type { EditionCompareLine, PushPayload } from '@bookorbit/types';

export const MAX_PAYLOAD_BYTES = 3000;

/** How many characters a compared text keeps, tried in order until the message fits. */
const TEXT_STEPS = [200, 120, 80, 50, 30, 15];

/**
 * The message as the device decrypts it. A message that is too long loses text, never structure:
 * first the compared texts and the sentence get shorter, and only then the comparison goes.
 */
export function encodePushPayload(payload: PushPayload): string {
  const compare = payload.compare?.filter(saysSomething) ?? null;
  const full: PushPayload = { ...payload, compare: compare?.length ? compare : null };
  const candidates = [
    full,
    ...TEXT_STEPS.map((limit) => shorten(full, limit)),
    ...TEXT_STEPS.map((limit) => ({ ...shorten(full, limit), compare: null })),
  ];
  for (const candidate of candidates) {
    const json = JSON.stringify(candidate);
    if (Buffer.byteLength(json) <= MAX_PAYLOAD_BYTES) return json;
  }
  throw new Error('Push payload can not be made to fit');
}

function saysSomething(line: EditionCompareLine): boolean {
  return line.verdict !== 'unknown' || Boolean(line.wanted) || Boolean(line.found);
}

function shorten(payload: PushPayload, limit: number): PushPayload {
  return {
    ...payload,
    title: cut(payload.title, limit * 2),
    text: cut(payload.text, limit * 4),
    compare:
      payload.compare?.map((line) => ({
        ...line,
        wanted: line.wanted === null ? null : cut(line.wanted, limit),
        found: line.found === null ? null : cut(line.found, limit),
      })) ?? null,
  };
}

function cut(text: string, limit: number): string {
  // By code point, so that no character is cut in half.
  const characters = Array.from(text);
  return characters.length <= limit
    ? text
    : `${characters
        .slice(0, limit - 1)
        .join('')
        .trimEnd()}…`;
}
