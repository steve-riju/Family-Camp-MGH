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
