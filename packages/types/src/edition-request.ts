import type { BookRequestMediaKind } from "./book-request";

/** How a recording was made. `dramatized` covers a full cast and an original production. */
export type EditionRecording = "unabridged" | "abridged" | "dramatized";

/** One concrete edition of a book as a public catalogue lists it: this narrator, this publisher, this year. */
export interface Edition {
  /** `provider:providerId` */
  key: string;
  provider: string;
  providerLabel: string;
  providerId: string;
  kind: BookRequestMediaKind;
  title: string;
  subtitle: string | null;
  authors: string[];
  narrators: string[];
  publisher: string | null;
  publishedYear: number | null;
  /** YYYY-MM-DD */
  publishedDate: string | null;
  /** ISO 639-1 */
  language: string | null;
  recording: EditionRecording | null;
  /** Read by a computer rather than a person, where the catalogue says so. */
  computerVoice: boolean;
  durationSeconds: number | null;
  pageCount: number | null;
  isbn13: string | null;
  asin: string | null;
  seriesName: string | null;
  seriesIndex: string | null;
  coverUrl: string | null;
  description: string | null;
  /** 0 to 5 */
  rating: number | null;
  ratingCount: number | null;
  /** Whether the rating is about this edition or about the book in any edition. */
  ratingFor: "edition" | "book" | null;
  /** A book this user can see that is the same work in the same medium. */
  inLibraryBookId: number | null;
  /** This user's open order for the same work and medium. */
  requestId: number | null;
}

export interface EditionSource {
  key: string;
  label: string;
  ok: boolean;
  count: number;
}

export interface EditionSearchResult {
  kind: BookRequestMediaKind;
  query: string;
  editions: Edition[];
  sources: EditionSource[];
}

export type EditionOrderState =
  "pending" | "searching" | "offered" | "waiting" | "fetching" | "downloading" | "importing" | "available" | "needs_review" | "failed" | "cancelled";

export type EditionCompareField = "title" | "author" | "narrator" | "recording" | "duration" | "language" | "format" | "year";
export type EditionCompareVerdict = "same" | "close" | "different" | "unknown";

/** One line of "what you want" against "what was found", with texts that are ready to show. */
export interface EditionCompareLine {
  field: EditionCompareField;
  verdict: EditionCompareVerdict;
  wanted: string | null;
  found: string | null;
}

/** A release the server found for an order, waiting for the yes or no of the person who ordered. */
export interface EditionOffer {
  id: string;
  offeredAt: string;
  releaseTitle: string;
  /** The indexer it comes from. */
  source: string;
  title: string | null;
  author: string | null;
  narrators: string[];
  recording: EditionRecording | null;
  language: string | null;
  format: string | null;
  bitrateKbps: number | null;
  sizeBytes: number | null;
  durationSeconds: number | null;
  /** Worked out from size and bitrate rather than stated. */
  durationEstimated: boolean;
  seeders: number | null;
  fileCount: number | null;
  postedAt: string | null;
  infoUrl: string | null;
  /** 0 to 100 */
  match: number;
  /** Further candidates behind this one. */
  others: number;
  compare: EditionCompareLine[];
}

export interface EditionOrder {
  requestId: number;
  /** Somebody else ordered it first; the offers go to them. */
  joined: boolean;
  state: EditionOrderState;
  edition: Edition;
  offer: EditionOffer | null;
  note: string | null;
  searchedAt: string | null;
  nextSearchAt: string | null;
  progressPercent: number | null;
  /** While downloading: when the last data arrived, once that is over an hour ago. */
  stalledSince: string | null;
  bookId: number | null;
  createdAt: string;
  updatedAt: string;
}
