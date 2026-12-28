import { Injectable, Logger } from '@nestjs/common';
import { NotificationType, Permission } from '@bookorbit/types';
import type { PushMessageType } from '@bookorbit/types';

import { sanitizeLogValue } from '../../common/utils/log-sanitize.utils';
import { AuthService } from '../auth/auth.service';
import { NotificationService } from '../notification/notification.service';
import { PushService } from '../push/push.service';
import type { EditionOrderReleaseRow, EditionOrderRow } from './edition-order.tables';
import { durationText, formatText } from './lib/match-release';

/** A phone that is off for a long weekend still gets the question. */
const OFFER_TTL_SECONDS = 3 * 24 * 60 * 60;
const ANSWERED_TTL_SECONDS = 24 * 60 * 60;

/**
 * Tells the person behind an order what happens to it: on their phones, and in the app's own
 * notifications where nobody else does that already.
 *
 * `BookRequestNotifier` announces a book that landed to everybody who asked for it, and failures and
 * held imports to those who manage requests. Whoever ordered hears of those here, unless they are
 * one of the managers and have just been told.
 */
@Injectable()
export class EditionOrderNotifier {
  private readonly logger = new Logger(EditionOrderNotifier.name);

  constructor(
    private readonly notifications: NotificationService,
    private readonly push: PushService,
    private readonly auth: AuthService,
  ) {}

  hasPhone(userId: number): Promise<boolean> {
    return this.push.hasDevices(userId);
  }

  async offer(order: EditionOrderRow, release: EditionOrderReleaseRow, reminder = false): Promise<void> {
    const title = order.edition.title;
    const detail = describeRelease(release);
    const question = `${detail}. Download it?`;
    if (!reminder) {
      await this.inApp(order.userId, NotificationType.BookRequestNeedsConfirmation, {
        title: 'Is this the right one?',
        message: `Something was found for "${title}": ${detail}`,
        requestId: order.requestId,
        meta: { offerId: String(release.id), bookTitle: title, detail },
      });
    }
    await this.push.send(
      order.userId,
      {
        v: 1,
        type: 'offer',
        requestId: order.requestId,
        offerId: String(release.id),
        title: reminder ? `Still waiting for your answer: ${title}` : `Found: ${title}`,
        text: order.note ? `${order.note} Here is another one: ${question}` : question,
        kind: order.edition.kind,
        compare: release.compare,
        match: release.match,
      },
      { urgency: 'high', topic: topicOf(order), ttlSeconds: OFFER_TTL_SECONDS },
    );
  }

  /** The question is settled, so it goes away on the person's other phones too, or is never delivered there. */
  async answered(order: EditionOrderRow, offerId: number | null): Promise<void> {
    if (offerId === null) return;
    await this.push.send(
      order.userId,
      {
        v: 1,
        type: 'answered',
        requestId: order.requestId,
        offerId: String(offerId),
        title: '',
        text: '',
        kind: order.edition.kind,
        compare: null,
        match: null,
      },
      { urgency: 'normal', topic: topicOf(order), ttlSeconds: ANSWERED_TTL_SECONDS },
    );
  }

  async waiting(order: EditionOrderRow): Promise<void> {
    const text = `${order.note ?? 'Nothing that fits yet.'} I keep looking.`;
    // Without the book's title in `meta`, which would make the website word it as a request for an approver.
    await this.inApp(order.userId, NotificationType.BookRequestNeedsRelease, {
      title: `Still looking for "${order.edition.title}"`.slice(0, 255),
      message: text,
      requestId: order.requestId,
    });
    await this.tell(order, 'waiting', order.edition.title, text);
  }

  /** `announced` when those who manage requests were told already, which may include this person. */
  async failed(order: EditionOrderRow, reason: string, options: { announced: boolean }): Promise<void> {
    if (!options.announced || !(await this.managesRequests(order.userId))) {
      await this.inApp(order.userId, NotificationType.BookRequestFailed, {
        title: 'Book request failed',
        message: `"${order.edition.title}": ${reason}`,
        requestId: order.requestId,
        meta: { bookTitle: order.edition.title },
      });
    }
    await this.tell(order, 'failed', order.edition.title, reason);
  }

  async needsReview(order: EditionOrderRow, reason: string): Promise<void> {
    if (!(await this.managesRequests(order.userId))) {
      await this.inApp(order.userId, NotificationType.BookRequestNeedsReview, {
        title: 'Book request needs review',
        message: `"${order.edition.title}": ${reason}`,
        requestId: order.requestId,
        meta: { bookTitle: order.edition.title },
      });
    }
    await this.tell(order, 'needs_review', order.edition.title, `It arrived and needs a look: ${reason}`);
  }

  /** The app's own notification went out with the import, to the same people. */
  async available(order: EditionOrderRow, userIds: readonly number[]): Promise<void> {
    for (const userId of new Set([order.userId, ...userIds])) {
      const text = order.note && userId === order.userId ? `It is in your library. ${order.note}` : 'It is in your library.';
      await this.tell({ ...order, userId }, 'available', order.edition.title, text);
    }
  }

  /** An administrator said no. The app's own notification about that exists already. */
  async turnedDown(order: EditionOrderRow, reason: string): Promise<void> {
    await this.tell(order, 'failed', order.edition.title, reason);
  }

  private async tell(order: EditionOrderRow, type: PushMessageType, title: string, text: string): Promise<void> {
    await this.push.send(
      order.userId,
      { v: 1, type, requestId: order.requestId, offerId: null, title, text, kind: order.edition.kind, compare: null, match: null },
      { urgency: 'normal', topic: topicOf(order) },
    );
  }

  private async managesRequests(userId: number): Promise<boolean> {
    const user = await this.auth.findActingUser(userId).catch(() => null);
    return user !== null && (user.isSuperuser || user.permissions.includes(Permission.ManageBookRequests));
  }

  /** A notification that can't be stored never stops the work it reports on. */
  private async inApp(
    userId: number,
    type: NotificationType,
    { title, message, requestId, meta }: { title: string; message: string; requestId: number; meta?: Record<string, unknown> },
  ): Promise<void> {
    await this.notifications
      .notify({ type, title, message, actionUrl: `/requests/${requestId}?tab=mine`, meta: { requestId, ...meta }, scope: { kind: 'user', userId } })
      .catch((error: unknown) => {
        this.logger.warn(
          `[edition_order.notify] [fail] requestId=${requestId} type=${type} error="${sanitizeLogValue(error instanceof Error ? error.message : String(error))}" - notification not stored`,
        );
      });
  }
}

/** One topic per order: a newer word about it replaces the older one a phone has not seen yet. */
function topicOf(order: EditionOrderRow): string {
  return `edition-order-${order.requestId}`;
}

/** "Read by Sean Barrett, about 35 h 17 min, MP3, 64 kbps, 1.0 GB, 85% match" */
function describeRelease({ found, match }: EditionOrderReleaseRow): string {
  const readers = found.narrators.slice(0, 3).join(', ');
  const length = durationText(found.durationSeconds);
  return [
    readers ? `Read by ${readers}` : found.recording === 'dramatized' ? 'A dramatization' : null,
    length && (found.durationEstimated ? `about ${length}` : length),
    formatText(found),
    sizeText(found.sizeBytes),
    `${match}% match`,
  ]
    .filter(Boolean)
    .join(', ');
}

function sizeText(bytes: number | null): string | null {
  if (!bytes || bytes <= 0) return null;
  if (bytes >= 999_500_000) return `${(bytes / 1_000_000_000).toFixed(1)} GB`;
  return bytes >= 999_500 ? `${Math.round(bytes / 1_000_000)} MB` : `${Math.max(1, Math.round(bytes / 1000))} KB`;
}
