/** Mirrors the admin DTOs in the backend (English-only admin portal). Money is integer paise. */

export interface AdminMe {
  id: number;
  username: string;
  displayName: string;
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
