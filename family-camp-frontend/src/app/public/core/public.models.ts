/** Mirrors the public backend DTOs (docs/10 §3). Money is integer paise; dates are ISO yyyy-MM-dd. */

export type Gender = 'MALE' | 'FEMALE';
export type AccommodationType = 'BED' | 'MAT';
export type AccommodationPool = 'FAMILY' | 'MALE' | 'FEMALE';
export type AgeCategory = 'CHILD' | 'ADULT';
export type PublicRegistrationStatus = 'OPEN' | 'NOT_YET_OPEN' | 'PAUSED' | 'CLOSED';
export type BookingStatus = 'PENDING_PAYMENT' | 'CONFIRMED' | 'PAYMENT_REVIEW' | 'CANCELLED';
export type PaymentStatus = 'NOT_INITIATED' | 'PENDING' | 'PAID' | 'FAILED' | 'PARTIALLY_REFUNDED' | 'REFUNDED';
export type VerificationResult = 'CONFIRMED' | 'PAYMENT_PENDING' | 'PAYMENT_REVIEW' | 'PAYMENT_FAILED';

export interface PublicCamp {
  eventName: string;
  eventDates: string[];
  accommodationNights: string[];
  registrationOpensAt: string;
  registrationClosesAt: string;
  registrationStatus: PublicRegistrationStatus;
  registrationOpen: boolean;
  publicHelpPhone: string | null;
  publicHelpEmail: string | null;
  termsVersion: string | null;
  childMaxAge: number;
  holdMinutes: number;
  languages: string[];
  currency: string;
}

export interface Rate {
  grossPerNight: number;
  subsidyPerNight: number;
  participantPerNight: number;
}

export interface PublicPricing {
  published: boolean;
  currency: string;
  childMaxAge: number | null;
  adultRegistrationFee: number | null;
  childRegistrationFee: number | null;
  bed: Rate | null;
  mat: Rate | null;
}

export interface PoolAvailability {
  nightDate: string;
  type: AccommodationType;
  pool: AccommodationPool;
  available: boolean;
}

export interface ParticipantRequest {
  fullName: string;
  age: number;
  gender: Gender;
  churchName: string;
  place: string;
  attendanceDates: string[];
  accommodationType: AccommodationType | null;
  matDormitory: Gender | null;
  accommodationNights: string[];
  accommodationPreference: string | null;
}

export interface BookingRequest {
  primaryMobile: string;
  confirmMobile: string;
  additionalMobile: string | null;
  email: string | null;
  preferredLanguage: 'en' | 'ta';
  participants: ParticipantRequest[];
  termsAccepted?: boolean;
  /** V13: pay the full accommodation amount without the MGH subsidy (one choice per booking). */
  subsidyOptOut?: boolean;
  /** V13: voluntary gift offering in paise (0 = none). The backend validates it and recalculates every total. */
  giftPaise?: number;
}

export interface ChargeLine {
  lineType: 'REGISTRATION' | 'ACCOMMODATION';
  nightDate: string | null;
  accommodationType: AccommodationType | null;
  gross: number;
  subsidy: number;
  subsidyWaived: number;
  net: number;
}

export interface ParticipantQuote {
  participantIndex: number;
  ageCategory: AgeCategory;
  registrationFee: number;
  accommodationType: AccommodationType | null;
  nightCount: number;
  accommodationGross: number;
  accommodationSubsidy: number;
  accommodationSubsidyWaived: number;
  accommodationNet: number;
  participantPayable: number;
  lines: ChargeLine[];
}

export interface QuoteAvailability {
  nightDate: string;
  type: AccommodationType;
  pool: AccommodationPool;
  requested: number;
  available: boolean;
}

export interface Quote {
  currency: string;
  registrationTotal: number;
  accommodationGross: number;
  accommodationSubsidy: number;
  grossTotal: number;
  subsidyTotal: number;
  payableTotal: number;
  participants: ParticipantQuote[];
  availability: QuoteAvailability[];
  allAvailable: boolean;
  /** V13 (as applied by the backend: always false without accommodation). */
  subsidyOptOut: boolean;
  subsidyWaived: number;
  /** The MGH subsidy this booking can receive = the difference between the two choices. */
  subsidyAvailable: number;
  accommodationNet: number;
  giftAmount: number;
  /** Registration + accommodation after subsidy, without the gift. payableTotal = feesTotal + giftAmount. */
  feesTotal: number;
}

export interface Checkout {
  bookingReference: string;
  bookingStatus: BookingStatus;
  paymentStatus: PaymentStatus;
  inventoryHoldExpiresAt: string | null;
  amount: number;
  currency: string;
  razorpay: { keyId: string; orderId: string } | null;
}

export interface VerifyRequest {
  bookingReference: string;
  razorpayOrderId: string;
  razorpayPaymentId: string;
  razorpaySignature: string;
}

export interface Verification {
  bookingReference: string;
  bookingStatus: BookingStatus;
  paymentStatus: PaymentStatus;
  result: VerificationResult;
}

export interface LookupNight {
  nightDate: string;
  type: AccommodationType;
  building: string | null;
  floor: string | null;
  room: string | null;
  allocationStatus: 'ALLOCATED' | 'AWAITING_ALLOCATION' | 'UNDER_REVIEW';
}

export interface LookupBooking {
  bookingReference: string;
  bookingStatus: BookingStatus;
  paymentStatus: PaymentStatus;
  participants: { name: string; church: string; place: string; accommodation: LookupNight[] }[];
}

// ------------------------------------------------------------------ V14 standalone gift offerings (no booking)

export interface GiftOfferingRequest {
  amountPaise: number;
  contributorName?: string | null;
  contributorMobile?: string | null;
  contributorEmail?: string | null;
}

/** SUCCESSFUL only after the backend verified the payment with Razorpay. */
export type GiftOfferingStatus = 'PENDING' | 'SUCCESSFUL' | 'FAILED' | 'NOT_COMPLETED' | 'REFUNDED' | 'PARTIALLY_REFUNDED';

export interface GiftOfferingReceipt {
  eventName: string;
  receiptNumber: string;
  contributorName: string | null;
  contributorMobile: string | null;
  contributorEmail: string | null;
  amountPaise: number;
  currency: string;
  paidAt: string;
  paymentReference: string;
  refundedPaise: number;
}

export interface GiftOffering {
  receiptNumber: string;
  accessToken: string;
  status: GiftOfferingStatus;
  amountPaise: number;
  currency: string;
  /** Present only while the offering can still be paid. */
  razorpay: { keyId: string; orderId: string } | null;
  /** Present only after verified success (from persisted data). */
  receipt: GiftOfferingReceipt | null;
}

export interface GiftOfferingVerifyRequest {
  receiptNumber: string;
  accessToken: string;
  razorpayOrderId: string;
  razorpayPaymentId: string;
  razorpaySignature: string;
}
