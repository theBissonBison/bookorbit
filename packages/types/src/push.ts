import type { BookRequestMediaKind } from "./book-request";
import type { EditionCompareLine } from "./edition-request";

/** `answered` takes a question back that was answered on another phone. It carries no text and is not shown. */
export type PushMessageType = "offer" | "answered" | "available" | "waiting" | "failed" | "needs_review" | "test";

/** What a phone receives, encrypted for it alone. At most 3000 bytes as JSON. */
export interface PushPayload {
  v: 1;
  type: PushMessageType;
  requestId: number | null;
  offerId: string | null;
  title: string;
  text: string;
  kind: BookRequestMediaKind | null;
  compare: EditionCompareLine[] | null;
  match: number | null;
}
