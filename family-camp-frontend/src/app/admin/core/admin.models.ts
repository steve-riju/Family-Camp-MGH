/** Mirrors the admin DTOs in the backend (English-only admin portal). Money is integer paise. */

export interface AdminMe {
  id: number;
  username: string;
  displayName: string;
  /** Still signed in with the shared initial password (warning only). */
  usingInitialPassword: boolean;
}

/** Server view of the inactivity window (backend-authoritative). */
export interface SessionInfo {
  admin: AdminMe;
  state: 'ACTIVE' | 'IDLE_WARNING';
  warningAt: string;
  expiresAt: string;
  serverTime: string;
  idleTimeoutSeconds: number;
  graceSeconds: number;
}

export interface AdminAccount {
  id: number;
  username: string;
  displayName: string;
  email: string | null;
  status: 'ACTIVE' | 'DISABLED';
  usingInitialPassword: boolean;
  you: boolean;
  lastLoginAt: string | null;
  createdAt: string;
  version: number;
}

export interface CreateAdminRequest {
  displayName: string;
  username: string;
  email: string | null;
}

export type RegistrationMode = 'SCHEDULED' | 'PAUSED' | 'CLOSED_PERMANENTLY';
export type RegistrationState =
  | 'OPEN'
  | 'NOT_YET_OPEN'
  | 'CLOSED'
  | 'PAUSED'
  | 'CLOSED_PERMANENTLY'
  | 'PRICING_NOT_LOCKED';

export interface CampSettings {
  eventName: string;
  /** ISO offset date-time in IST, e.g. 2026-12-26T00:00:00+05:30 */
  registrationOpensAt: string;
  /** Closing minute (A7): submissions accepted until the end of this minute, IST. */
  registrationClosesAt: string;
  /** Stored exclusive instant (closing minute + 1 minute). */
  registrationClosesAtExclusive: string;
  registrationMode: RegistrationMode;
  modeReason: string | null;
  registrationState: RegistrationState;
  pricingLocked: boolean;
  publicHelpPhone: string | null;
  publicHelpEmail: string | null;
  termsVersion: string | null;
  businessZone: string;
  campDates: string[];
  accommodationNights: string[];
  updatedAt: string | null;
  updatedBy: number | null;
  version: number;
}

export interface EventSettingsUpdate {
  eventName: string;
  publicHelpPhone: string | null;
  publicHelpEmail: string | null;
  termsVersion: string | null;
  version: number;
}

export interface RegistrationWindowUpdate {
  /** IST local date-time, yyyy-MM-ddTHH:mm:ss. closesAt is the closing minute (accepted through HH:mm:59). */
  opensAt: string;
  closesAt: string;
  reason: string;
  version: number;
}

export interface Pricing {
  id: number;
  versionLabel: string;
  status: 'DRAFT' | 'LOCKED';
  locked: boolean;
  childMaxAge: number;
  adultRegistrationFeePaise: number;
  childRegistrationFeePaise: number;
  bedGrossPerNightPaise: number;
  bedSubsidyPerNightPaise: number;
  bedNetPerNightPaise: number;
  matGrossPerNightPaise: number;
  matSubsidyPerNightPaise: number;
  matNetPerNightPaise: number;
  lockedAt: string | null;
  lockedBy: number | null;
  version: number;
}

export interface PricingDraftUpdate {
  adultRegistrationFeePaise: number;
  childRegistrationFeePaise: number;
  bedGrossPerNightPaise: number;
  bedSubsidyPerNightPaise: number;
  matGrossPerNightPaise: number;
  matSubsidyPerNightPaise: number;
  version: number;
}

export type GenderPolicy = 'MALE' | 'FEMALE' | 'FAMILY';
export type AccommodationType = 'BED' | 'MAT';

export interface Room {
  id: number;
  floorId: number;
  roomCode: string;
  genderPolicy: GenderPolicy;
  accommodationType: AccommodationType;
  physicalCapacity: number;
  bedStock: number;
  matStock: number;
  active: boolean;
  notes: string | null;
  version: number;
}

export interface Floor {
  id: number;
  buildingId: number;
  name: string;
  sortOrder: number;
  active: boolean;
  version: number;
  rooms: Room[] | null;
}

export interface Building {
  id: number;
  name: string;
  notes: string | null;
  sortOrder: number;
  active: boolean;
  version: number;
  floors: Floor[] | null;
}

export interface BuildingInput {
  name: string;
  notes: string | null;
  sortOrder: number;
  active?: boolean;
  version?: number;
}

export interface FloorInput {
  name: string;
  sortOrder: number;
  active?: boolean;
  version?: number;
}

export interface RoomInput {
  roomCode: string;
  genderPolicy: GenderPolicy;
  physicalCapacity: number;
  bedStock: number;
  matStock: number;
  notes: string | null;
  active?: boolean;
  reason?: string | null;
  version?: number;
}

export interface PoolSummary {
  type: AccommodationType;
  pool: GenderPolicy;
  total: number;
  held: number;
  paidUnallocated: number;
  allocated: number;
  available: number;
  configuredRoomStock: number;
  consistent: boolean;
}

export interface InventorySummary {
  nights: { nightDate: string; pools: PoolSummary[] }[];
  consistent: boolean;
}

/** GET /admin/dashboard/summary. Registrations follow A8 (unpaid checkouts are never counted). Money in paise. */
export interface DashboardSummary {
  generatedAt: string;
  registrations: {
    registrations: number;
    confirmedBookings: number;
    paymentReviewBookings: number;
    cancelledBookings: number;
    participants: number;
    adults: number;
    children: number;
    unpaidCheckouts: number;
  };
  attendance: { date: string; confirmed: number; adults: number; children: number; underReview: number }[];
  accommodation: DashboardPoolNight[];
  money: {
    registrationFees: number;
    accommodationGross: number;
    accommodationSubsidy: number;
    payable: number;
    verifiedCollections: number;
    manualCollections: number;
    refundsProcessed: number;
    refundsPending: number;
    netCollections: number;
    /** V13 */
    fullPaymentBookings: number;
    subsidyWaived: number;
    giftOfferings: number;
    /** V14 standalone gift offerings (no booking): verified count and amount net of refunds; not in netCollections. */
    standaloneGiftCount: number;
    standaloneGiftNet: number;
  };
  payments: { capturedCount: number; failedCount: number; inProgressCount: number };
  exceptions: {
    openPaymentReviews: number;
    openNotifications: number;
    criticalNotifications: number;
    staleUnpaidCheckouts: number;
    webhookFailures: number;
    emailFailures: number;
    emailsQueued: number;
    inventoryDiscrepancies: number;
    integrityIssues: number;
    refundsPending: number;
  };
  recentNotifications: {
    id: number;
    type: string;
    severity: 'INFO' | 'WARNING' | 'CRITICAL';
    title: string;
    status: string;
    bookingReference: string | null;
    createdAt: string;
  }[];
}

export interface DashboardPoolNight {
  night: string;
  type: 'BED' | 'MAT';
  pool: 'FAMILY' | 'MALE' | 'FEMALE';
  total: number;
  held: number;
  paidUnallocated: number;
  allocated: number;
  available: number;
  requestedConfirmed: number;
  requestedUnderReview: number;
  consistent: boolean;
}

// ------------------------------------------------------------------ bookings (docs/06 §4)

export type AdminBookingStatus = 'PENDING_PAYMENT' | 'CONFIRMED' | 'PAYMENT_REVIEW' | 'CANCELLED';

/** List/export filters; the export uses exactly the same object so it matches the screen. */
/** docs/06 §5 participant search. Empty strings = no filter. */
export interface ParticipantFilters {
  q?: string;
  scope?: '' | 'CANCELLED' | 'UNPAID';
  ageClass?: '' | 'CHILD' | 'ADULT';
  gender?: '' | 'MALE' | 'FEMALE';
  day?: string;
  accommodation?: '' | 'ANY' | 'NONE' | 'BED' | 'MAT_MALE' | 'MAT_FEMALE';
  room?: '' | 'AWAITING' | 'ALLOCATED' | 'REVIEW';
  duplicates?: boolean;
  sort?: string;
}

export interface ParticipantRow {
  id: number;
  fullName: string;
  age: number;
  ageCategory: 'CHILD' | 'ADULT';
  gender: 'MALE' | 'FEMALE';
  churchName: string;
  place: string;
  status: 'ACTIVE' | 'CANCELLED';
  bookingReference: string;
  bookingStatus: AdminBookingStatus;
  attendanceDates: string[];
  accommodationType: 'BED' | 'MAT' | null;
  pool: 'FAMILY' | 'MALE' | 'FEMALE' | null;
  nights: { night: string; status: string; room: string | null }[];
  possibleDuplicate: boolean;
}

export interface ParticipantPage {
  items: ParticipantRow[];
  total: number;
  page: number;
  size: number;
}

export interface BookingFilters {
  q?: string;
  status?: AdminBookingStatus | '';
  paymentStatus?: string;
  includeUnpaid?: boolean;
  accommodation?: 'ANY' | 'NONE' | 'BED' | 'MAT' | '';
  night?: string;
  createdFrom?: string;
  createdTo?: string;
  sort?: string;
}

export interface BookingRow {
  reference: string;
  bookingStatus: AdminBookingStatus;
  paymentStatus: string;
  maskedMobile: string;
  leadName: string | null;
  leadChurch: string | null;
  leadPlace: string | null;
  participants: number;
  adults: number;
  children: number;
  accommodationNights: number;
  payable: number;
  paid: number;
  openReview: boolean;
  createdAt: string;
  confirmedAt: string | null;
}

export interface BookingPage {
  items: BookingRow[];
  total: number;
  page: number;
  size: number;
}

export interface BookingDetail {
  reference: string;
  bookingStatus: AdminBookingStatus;
  paymentStatus: string;
  maskedMobile: string;
  maskedAdditionalMobile: string | null;
  maskedEmail: string | null;
  preferredLanguage: string;
  termsVersion: string | null;
  termsAcceptedAt: string | null;
  createdAt: string;
  updatedAt: string;
  confirmedAt: string | null;
  cancelledAt: string | null;
  version: number;
  /** V13: subsidyOptOut = full accommodation amount chosen; feesTotal = registration + accommodationNet (no gift). */
  totals: {
    revision: number; registration: number; accommodationGross: number; accommodationSubsidy: number; payable: number;
    subsidyOptOut: boolean; subsidyWaived: number; accommodationNet: number; gift: number; feesTotal: number;
  };
  financials: { captured: number; manualCollected: number; refunded: number; balance: number };
  participants: {
    id: number;
    fullName: string;
    age: number;
    ageCategory: 'CHILD' | 'ADULT';
    gender: 'MALE' | 'FEMALE';
    churchName: string;
    place: string;
    status: string;
    attendanceDates: string[];
    accommodationType: 'BED' | 'MAT' | null;
    matDormitory: 'MALE' | 'FEMALE' | null;
    accommodationPreference: string | null;
    nights: { night: string; type: string; pool: string; status: string; room: string | null }[];
    charge: { registrationFee: number; accommodationGross: number; accommodationSubsidy: number; accommodationNet: number; payable: number;
      accommodationSubsidyWaived: number } | null;
  }[];
  paymentAttempts: {
    attemptNo: number;
    orderStatus: string;
    providerOrderId: string | null;
    amount: number;
    createdAt: string;
    transactions: {
      providerPaymentId: string;
      status: string;
      amount: number;
      method: string | null;
      verifiedVia: string | null;
      applicationResult: string | null;
      errorCode: string | null;
      createdAt: string;
    }[];
  }[];
  reviewCases: { id: number; reason: string; status: string; resolution: string | null; resolutionNote: string | null; createdAt: string; resolvedAt: string | null }[];
  refunds: Refund[];
  manualCollections: ManualCollection[];
  modifications: Modification[];
  /** D6: participants who may already be registered in another paid booking (warning only). */
  duplicates: DuplicateWarning[];
  emails: { id: number; template: string; status: string; attempts: number; lastError: string | null; createdAt: string; sentAt: string | null }[];
  history: { at: string; actor: string; action: string; reason: string | null }[];
}

export interface ContactDetails {
  primaryMobile: string;
  additionalMobile: string | null;
  email: string | null;
}

// payment review queue, refunds, manual collections, notifications

export type ReviewReason =
  | 'LATE_PAYMENT_NO_INVENTORY'
  | 'AMOUNT_MISMATCH'
  | 'CURRENCY_MISMATCH'
  | 'DUPLICATE_PAYMENT'
  | 'CANCELLED_BOOKING_PAYMENT'
  | 'RECONCILIATION_MISMATCH';

export type ReviewResolution =
  | 'ACCOMMODATION_PROVIDED'
  | 'CONFIRMED_WITHOUT_ACCOMMODATION'
  | 'REFUND_RECORDED'
  | 'NO_ACTION_REQUIRED';

export interface ReviewRow {
  id: number;
  reason: ReviewReason;
  status: 'OPEN' | 'RESOLVED';
  resolution: string | null;
  bookingReference: string;
  bookingStatus: string;
  leadName: string | null;
  amountPaise: number;
  currency: string | null;
  providerPaymentId: string | null;
  createdAt: string;
  resolvedAt: string | null;
}

export interface ReviewPage {
  items: ReviewRow[];
  total: number;
  page: number;
  size: number;
  openCount: number;
}

export interface Refund {
  id: number;
  reviewCaseId: number | null;
  amountPaise: number;
  method: string;
  reference: string | null;
  status: 'PENDING' | 'PROCESSED' | 'FAILED' | 'CANCELLED';
  reason: string;
  processedAt: string | null;
  createdAt: string;
  version: number;
}

export interface ManualCollection {
  id: number;
  amountPaise: number;
  method: string;
  reference: string | null;
  receivedAt: string;
  note: string | null;
  recordedBy: string;
  createdAt: string;
}

export interface ReviewDetail {
  id: number;
  reason: ReviewReason;
  status: 'OPEN' | 'RESOLVED';
  resolution: string | null;
  resolutionNote: string | null;
  resolvedBy: string | null;
  createdAt: string;
  resolvedAt: string | null;
  version: number;
  booking: {
    reference: string;
    bookingStatus: string;
    paymentStatus: string;
    leadName: string | null;
    participants: number;
    payablePaise: number;
    createdAt: string;
    confirmedAt: string | null;
  };
  payment: {
    providerPaymentId: string;
    providerOrderId: string;
    status: string;
    amountPaise: number;
    currency: string;
    method: string | null;
    verifiedVia: string | null;
    applicationResult: string | null;
    orderAmountPaise: number;
    orderCurrency: string;
    capturedAt: string | null;
  } | null;
  accommodation: { night: string; accommodationType: string; pool: string; needed: number; available: number; sufficient: boolean }[];
  accommodationAvailable: boolean;
  accommodationNetPaise: number;
  maxRefundPaise: number;
  allowedResolutions: ReviewResolution[];
  refunds: Refund[];
  money: { captured: number; manualCollected: number; refunded: number; balance: number };
}

export interface RefundInput {
  amountPaise: number;
  method: string;
  reference: string | null;
  status: 'PENDING' | 'PROCESSED';
  processedAt: string | null;
}

export interface ResolveReview {
  resolution: ReviewResolution;
  note: string;
  version: number;
  refund: RefundInput | null;
}

export interface ManualCollectionInput {
  amountPaise: number;
  method: string;
  reference: string | null;
  receivedAt: string;
  note: string;
  /** The recorded difference (D9) this money settles. */
  modificationId?: number | null;
}

export interface DuplicateWarning {
  participantId: number;
  participantName: string;
  otherParticipantId: number;
  otherName: string;
  otherAge: number;
  otherChurch: string;
  otherPlace: string;
  otherReference: string;
  otherBookingStatus: string;
}

// ---- D9 edits and cancellations

export interface Modification {
  id: number;
  type: 'EDIT' | 'CANCEL_PARTICIPANTS' | 'CANCEL_BOOKING' | 'PAYMENT_REVIEW_RESOLUTION';
  reason: string;
  previousPayable: number;
  revisedPayable: number;
  difference: number;
  settlementStatus: 'NOT_REQUIRED' | 'PENDING_COLLECTION' | 'PENDING_REFUND' | 'SETTLED' | 'WAIVED';
  outstanding: number;
  settlementNote: string | null;
  modifiedBy: string;
  createdAt: string;
  settledAt: string | null;
  version: number;
}

export interface ParticipantEditInput {
  participantId: number | null;
  fullName: string;
  age: number;
  gender: 'MALE' | 'FEMALE';
  churchName: string;
  place: string;
  attendanceDates: string[];
  accommodationType: 'BED' | 'MAT' | null;
  matDormitory: 'MALE' | 'FEMALE' | null;
  accommodationNights: string[];
  accommodationPreference: string | null;
}

/** Leave all three contact fields null to keep the current contact details. */
export interface BookingEditInput {
  version: number;
  reason: string;
  primaryMobile: string | null;
  additionalMobile: string | null;
  email: string | null;
  participants: ParticipantEditInput[];
  /** V13: booking-level subsidy choice and gift offering (paise); the backend re-prices and validates. */
  subsidyOptOut: boolean;
  giftPaise: number;
}

/** participantIds empty = the whole booking. */
export interface BookingCancelInput {
  version: number;
  reason: string;
  participantIds: number[];
}

export interface ChangePreview {
  previousPayable: number;
  revisedPayable: number;
  difference: number;
  settlement: 'NOT_REQUIRED' | 'PENDING_COLLECTION' | 'PENDING_REFUND';
  changes: string[];
  roomsReleased: string[];
  unavailable: string[];
  canApply: boolean;
}

export interface ChangeResult {
  modificationId: number;
  difference: number;
  settlement: string;
  preview: ChangePreview;
}

export interface AdminNotification {
  id: number;
  type: string;
  severity: 'INFO' | 'WARNING' | 'CRITICAL';
  title: string;
  message: string;
  bookingReference: string | null;
  relatedEntityType: string | null;
  relatedEntityId: string | null;
  reviewCaseId: number | null;
  reviewCaseOpen: boolean;
  status: 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED';
  read: boolean;
  createdAt: string;
  acknowledgedAt: string | null;
  resolvedAt: string | null;
}

export interface NotificationPage {
  items: AdminNotification[];
  total: number;
  page: number;
  size: number;
  unread: number;
}

export interface NotificationCounts {
  unread: number;
  openReviews: number;
}

// room allocation (manual, per participant per night)

export interface AllocationNight {
  accommodationNightId: number;
  night: string;
  allocationId: number | null;
  allocationVersion: number | null;
  roomId: number | null;
  roomLabel: string | null;
}

export interface AllocationParticipant {
  participantId: number;
  fullName: string;
  age: number;
  ageCategory: 'CHILD' | 'ADULT';
  gender: 'MALE' | 'FEMALE';
  churchName: string;
  place: string;
  bookingReference: string;
  accommodationType: 'BED' | 'MAT';
  pool: 'MALE' | 'FEMALE' | 'FAMILY';
  preference: string | null;
  nights: AllocationNight[];
}

export interface AllocationQueuePage {
  items: AllocationParticipant[];
  total: number;
  page: number;
  size: number;
  counts: { waiting: number; allocated: number };
}

export interface AllocationFilters {
  show: 'waiting' | 'all';
  pool: string;
  night: string;
  q: string;
}

export interface RoomOption {
  roomId: number;
  building: string;
  floor: string;
  roomCode: string;
  label: string;
  genderPolicy: 'MALE' | 'FEMALE' | 'FAMILY';
  physicalCapacity: number;
  stock: number;
  notes: string | null;
  nights: { night: string; allocated: number; remaining: number }[];
}

export interface RoomOccupant {
  allocationId: number;
  version: number;
  accommodationNightId: number;
  fullName: string;
  age: number;
  gender: string;
  ageCategory: string;
  bookingReference: string;
  accommodationType: string;
  assignedAt: string;
  assignedBy: string;
  note: string | null;
}

export interface RoomOccupancy {
  room: RoomOption;
  nights: { night: string; occupants: RoomOccupant[] }[];
}

export interface AllocationView {
  allocationId: number;
  version: number;
  accommodationNightId: number;
  participantId: number;
  night: string;
  roomId: number;
  roomLabel: string;
}

// reports (docs/12) — one generic table model; money is paise, dates ISO, date-times IST ISO
export type ReportColumnType = 'text' | 'int' | 'money' | 'date' | 'datetime';
export type ReportCell = string | number | null;

export interface ReportColumn {
  key: string;
  label: string;
  type: ReportColumnType;
  total: boolean;
}

export interface ReportSection {
  title: string;
  note: string | null;
  columns: ReportColumn[];
  rows: ReportCell[][];
  totals: ReportCell[] | null;
  truncated: boolean;
}

export interface ReportStat {
  label: string;
  value: number;
  type: 'int' | 'money';
}

export interface Report {
  code: string;
  title: string;
  description: string;
  generatedAt: string;
  filters: Record<string, string>;
  notes: string[];
  stats: ReportStat[];
  sections: ReportSection[];
}

export interface ReportInfo {
  code: string;
  title: string;
  group: string;
  description: string;
  filters: string[];
}

export interface ReportCatalog {
  reports: ReportInfo[];
  days: string[];
  nights: string[];
}

export interface ReportFilters {
  from?: string;
  to?: string;
  status?: string;
  day?: string;
  night?: string;
  ageClass?: string;
  accommodation?: string;
  q?: string;
}

/** Database backup job (latest only). Only the admin who started it ("mine") may download it. */
export interface BackupStatus {
  id: string;
  state: 'RUNNING' | 'READY' | 'FAILED' | 'DOWNLOADED' | 'EXPIRED';
  requestedBy: string;
  mine: boolean;
  startedAt: string;
  finishedAt: string | null;
  expiresAt: string | null;
  tablesDone: number;
  tablesTotal: number;
  sizeBytes: number | null;
  rows: number | null;
  fileName: string;
}

// ------------------------------------------------------------------ V14 standalone gift offerings (no booking)

/** SUCCESSFUL = verified captured payment; PENDING / FAILED / NOT_COMPLETED never count as collected. */
export type GiftOfferingStatus = 'SUCCESSFUL' | 'PENDING' | 'FAILED' | 'NOT_COMPLETED' | 'REFUNDED' | 'PARTIALLY_REFUNDED';

export interface GiftOfferingRow {
  id: number;
  receiptNumber: string;
  contributorName: string | null;
  contributorEmail: string | null;
  contributorMobile: string | null;
  amountPaise: number;
  refundedPaise: number;
  status: GiftOfferingStatus;
  paymentReference: string | null;
  paidAt: string | null;
  createdAt: string;
}

export interface GiftOfferingPage {
  items: GiftOfferingRow[];
  page: number;
  size: number;
  total: number;
  summary: { successfulCount: number; collectedPaise: number; refundedPaise: number; netPaise: number };
}

export interface GiftOfferingFilters {
  q: string;
  status: string;
  from: string;
  to: string;
  sort: string;
  direction: 'asc' | 'desc';
}

export interface GiftOfferingDetail {
  id: number;
  receiptNumber: string;
  contributorName: string | null;
  contributorEmail: string | null;
  contributorMobile: string | null;
  amountPaise: number;
  currency: string;
  status: GiftOfferingStatus;
  paymentStatus: string;
  refundStatus: string;
  refundedPaise: number;
  refundablePaise: number;
  providerOrderId: string | null;
  providerPaymentId: string | null;
  paymentMethod: string | null;
  verifiedVia: string | null;
  paidAt: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
  payments: {
    providerPaymentId: string; status: string; amountPaise: number; currency: string; method: string | null;
    firstVerifiedVia: string; signatureVerified: boolean; applicationResult: string | null; errorCode: string | null;
    errorDescription: string | null; capturedAt: string | null; failedAt: string | null; createdAt: string;
  }[];
  refunds: { id: number; amountPaise: number; method: string; externalReference: string | null; reason: string; recordedBy: string; recordedAt: string }[];
  emails: { status: string; attempts: number; lastError: string | null; createdAt: string; sentAt: string | null }[];
}

export interface GiftRefundInput {
  version: number;
  amountPaise: number;
  method: string;
  externalReference: string | null;
  reason: string;
}
