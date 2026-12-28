/** What a bracket after a title says about the edition or the recording rather than about the work. */
const EDITION_NOTE =
  /annotat|dramati[sz]|(?:un)?abridged|edition|illustrated|audio\s?book|classics|full[\s-]cast|original|tie-in|re-?issue|remaster|version|narrat|radio|\b(?:book|vol(?:ume)?|part|no)\b\.?\s*\d|#\s*\d/i;

const TRAILING_NOTE =
  /\s*(?:[:,–—]|\s-)\s*(?:(?:an? )?(?:unabridged|abridged|annotated)(?: edition| audiobook)?|a novel|(?:book|volume|vol\.?)\s*\d+)\s*$/i;

/**
 * The title of the work behind an edition: "Bleak House (Annotated)" and "Bleak House [Dramatised]"
 * are both Bleak House. What is searched for, and what two editions of one work have to agree on to
 * become one request.
 */
export function cleanWorkTitle(title: string): string {
  let cleaned = title
    .replace(/\s*\[[^\]]*\]/g, ' ')
    .replace(/\s*\(([^)]*)\)/g, (whole: string, note: string) => (EDITION_NOTE.test(note) ? ' ' : whole))
    .replace(/\s+/g, ' ')
    .trim();
  for (let before = ''; before !== cleaned;) {
    before = cleaned;
    cleaned = cleaned.replace(TRAILING_NOTE, '').trim();
  }
  return cleaned || title.trim();
}

/** The title without its subtitle, or null when it has none: a source files many a book under the short one. */
export function titleWithoutSubtitle(title: string): string | null {
  const main = title.split(/:|\s[-–—]\s/)[0]!.trim();
  return main && main !== title.trim() ? main : null;
}
