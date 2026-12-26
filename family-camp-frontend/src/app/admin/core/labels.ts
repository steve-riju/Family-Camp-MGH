/** Plain-English labels for backend codes in the admin portal (English only, decision 5). */

export const BOOKING_STATUS_LABEL: Record<string, string> = {
  PENDING_PAYMENT: 'Unpaid checkout',
  CONFIRMED: 'Confirmed',
  PAYMENT_REVIEW: 'Payment review',
  CANCELLED: 'Cancelled',
};

export const PAYMENT_STATUS_LABEL: Record<string, string> = {
  NOT_INITIATED: 'Not started',
  PENDING: 'Pending',
  PAID: 'Paid',
  FAILED: 'Failed',
  PARTIALLY_REFUNDED: 'Partly refunded',
  REFUNDED: 'Refunded',
};

/** V14 standalone gift offering status (display). */
export const GIFT_STATUS_LABEL: Record<string, string> = {
  SUCCESSFUL: 'Successful',
  PENDING: 'Pending',
  FAILED: 'Failed',
  NOT_COMPLETED: 'Not completed',
  REFUNDED: 'Refunded',
  PARTIALLY_REFUNDED: 'Partly refunded',
};

/** "PAYMENT_AFTER_REGISTRATION_CLOSE" → "Payment after registration close". */
export function humanize(code: string | null | undefined): string {
  if (!code) {
    return '';
  }
  const s = code.replace(/_/g, ' ').toLowerCase();
  return s.charAt(0).toUpperCase() + s.slice(1);
}

export function bookingStatusLabel(code: string): string {
  return BOOKING_STATUS_LABEL[code] ?? humanize(code);
}

export function paymentStatusLabel(code: string): string {
  return PAYMENT_STATUS_LABEL[code] ?? humanize(code);
}

const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];

/** "15 Jan" from an ISO calendar date, without any time-zone shift. */
export function dayMonth(iso: string): string {
  const [, m, d] = iso.split('-').map(Number);
  return `${d} ${MONTHS[m - 1]}`;
}

export function poolLabel(type: string, pool: string): string {
  if (type === 'BED') {
    return 'Bed, family room';
  }
  return pool === 'MALE' ? "Mat, men's dorm" : "Mat, women's dorm";
}

/** Saves a downloaded blob under the server-provided filename. */
export function saveBlob(blob: Blob, contentDisposition: string | null, fallback: string): void {
  const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(contentDisposition ?? '');
  const name = match ? decodeURIComponent(match[1]) : fallback;
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = name;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export const REVIEW_REASON_LABEL: Record<string, string> = {
  LATE_PAYMENT_NO_INVENTORY: 'Late payment, places gone',
  AMOUNT_MISMATCH: 'Amount does not match',
  CURRENCY_MISMATCH: 'Currency does not match',
  DUPLICATE_PAYMENT: 'Duplicate payment',
  CANCELLED_BOOKING_PAYMENT: 'Payment on a cancelled booking',
  RECONCILIATION_MISMATCH: 'Reconciliation mismatch',
};

/** What each resolution does, in the words shown on the resolve form. */
export const RESOLUTION_LABEL: Record<string, { title: string; help: string }> = {
  ACCOMMODATION_PROVIDED: {
    title: 'Provide the accommodation',
    help: 'Re-reserves every requested night and confirms the booking. Only possible while all those places are free.',
  },
  CONFIRMED_WITHOUT_ACCOMMODATION: {
    title: 'Confirm without accommodation',
    help: 'Confirms attendance, cancels the stay and records the accommodation amount as a refund due.',
  },
  REFUND_RECORDED: {
    title: 'Record a refund',
    help: 'Record a refund you make in the Razorpay dashboard or by bank, UPI or cash. Nothing is sent to Razorpay from here.',
  },
  NO_ACTION_REQUIRED: {
    title: 'No action needed',
    help: 'Close the case with a note. Any money difference stays visible in the booking balance.',
  },
};

export function reviewReasonLabel(code: string): string {
  return REVIEW_REASON_LABEL[code] ?? humanize(code);
}

export const REFUND_METHODS = ['RAZORPAY_DASHBOARD', 'BANK_TRANSFER', 'UPI', 'CASH', 'OTHER'];
export const COLLECTION_METHODS = ['CASH', 'UPI', 'BANK_TRANSFER', 'RAZORPAY_PAYMENT_LINK', 'OTHER'];

/** Current IST wall-clock time as "YYYY-MM-DDTHH:mm" for datetime-local inputs, independent of the browser zone. */
export function nowIstInput(now: Date = new Date()): string {
  const ist = new Date(now.getTime() + 330 * 60_000);
  return ist.toISOString().substring(0, 16);
}
