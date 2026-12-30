/** One thing an app keeps for its user: a setting, a word, a choice. */
export interface AppDataEntry {
  key: string;
  /** Any JSON value, or null for something that was removed. */
  value: unknown;
  /** When it was changed on the device, in milliseconds since 1970. The newest change wins. */
  at: number;
}

export interface AppDataPage {
  entries: AppDataEntry[];
  /** Pass it as `since` to hear only of later changes. */
  cursor: string;
  hasMore: boolean;
  /** How many entries the server holds, removed ones included. */
  total: number;
}
