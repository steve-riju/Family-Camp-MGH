import { HttpClient, HttpParams, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../core/api/api-response';
import {
  GiftOfferingDetail,
  GiftOfferingFilters,
  GiftOfferingPage,
  GiftRefundInput,
  BackupStatus,
  AllocationFilters,
  AllocationQueuePage,
  AllocationView,
  BookingCancelInput,
  BookingDetail,
  BookingEditInput,
  DuplicateWarning,
  ChangePreview,
  ChangeResult,
  Modification,
  ParticipantFilters,
  ParticipantPage,
  RefundInput,
  BookingFilters,
  BookingPage,
  Building,
  ContactDetails,
  BuildingInput,
  CampSettings,
  DashboardSummary,
  EventSettingsUpdate,
  Floor,
  FloorInput,
  InventorySummary,
  ManualCollection,
  ManualCollectionInput,
  NotificationCounts,
  NotificationPage,
  Refund,
  Report,
  ReportCatalog,
  ReportFilters,
  ResolveReview,
  RoomOccupancy,
  RoomOption,
  ReviewDetail,
  ReviewPage,
  Pricing,
  PricingDraftUpdate,
  RegistrationWindowUpdate,
  Room,
  RoomInput,
  AdminAccount,
  CreateAdminRequest,
} from './admin.models';

/** Typed client for /api/v1/admin. The backend enforces every rule; this only transports. */
@Injectable({ providedIn: 'root' })
export class AdminApiService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBaseUrl}/admin`;

  // dashboard
  getBackup(): Observable<BackupStatus | null> {
    return this.unwrap(this.http.get<ApiResponse<BackupStatus | null>>(`${this.base}/backup`));
  }

  /** Re-checks the admin's own password on the server, then starts the backup in the background. */
  startBackup(password: string): Observable<BackupStatus> {
    return this.unwrap(this.http.post<ApiResponse<BackupStatus>>(`${this.base}/backup`, { password }));
  }

  downloadBackup(id: string): Observable<HttpResponse<Blob>> {
    return this.http.get(`${this.base}/backup/${encodeURIComponent(id)}/download`, { responseType: 'blob', observe: 'response' });
  }

  getAdmins(): Observable<AdminAccount[]> {
    return this.unwrap(this.http.get<ApiResponse<AdminAccount[]>>(`${this.base}/admins`));
  }

  createAdmin(body: CreateAdminRequest): Observable<AdminAccount> {
    return this.unwrap(this.http.post<ApiResponse<AdminAccount>>(`${this.base}/admins`, body));
  }

  disableAdmin(id: number, version: number, reason: string | null): Observable<AdminAccount> {
    return this.unwrap(
      this.http.post<ApiResponse<AdminAccount>>(`${this.base}/admins/${id}/disable`, { version, reason }),
    );
  }

  getDashboardSummary(): Observable<DashboardSummary> {
    return this.get<DashboardSummary>('/dashboard/summary');
  }

  // bookings
  getBookings(filters: BookingFilters, page: number, size: number): Observable<BookingPage> {
    const params = bookingParams(filters).set('page', page).set('size', size);
    return this.unwrap(this.http.get<ApiResponse<BookingPage>>(`${this.base}/bookings`, { params }));
  }
  getParticipants(filters: ParticipantFilters, page: number, size: number): Observable<ParticipantPage> {
    let params = new HttpParams().set('page', page).set('size', size);
    for (const [k, v] of Object.entries(filters)) {
      if (v !== '' && v !== false && v !== undefined && v !== null) {
        params = params.set(k, String(v));
      }
    }
    return this.unwrap(this.http.get<ApiResponse<ParticipantPage>>(`${this.base}/participants`, { params }));
  }
  getBooking(reference: string): Observable<BookingDetail> {
    return this.get<BookingDetail>(`/bookings/${encodeURIComponent(reference)}`);
  }
  /** Audited on the server (CONTACT_REVEALED). */
  revealContact(reference: string): Observable<ContactDetails> {
    return this.post<ContactDetails>(`/bookings/${encodeURIComponent(reference)}/contact`, {});
  }
  /** XLSX of the filtered list; audited on the server (REPORT_EXPORTED). */
  exportBookings(filters: BookingFilters, includeContact: boolean): Observable<HttpResponse<Blob>> {
    const params = bookingParams(filters).set('includeContact', includeContact);
    return this.http.get(`${this.base}/bookings/export`, { params, responseType: 'blob', observe: 'response' });
  }

  // payment reviews, refunds, manual collections
  getReviews(status: string, reason: string, page: number, size: number): Observable<ReviewPage> {
    let params = new HttpParams().set('status', status).set('page', page).set('size', size);
    if (reason) {
      params = params.set('reason', reason);
    }
    return this.unwrap(this.http.get<ApiResponse<ReviewPage>>(`${this.base}/payment-reviews`, { params }));
  }
  // ---- V14 standalone gift offerings
  getGiftOfferings(f: GiftOfferingFilters, page: number, size: number): Observable<GiftOfferingPage> {
    let params = new HttpParams().set('page', page).set('size', size).set('sort', f.sort).set('direction', f.direction);
    for (const k of ['q', 'status', 'from', 'to'] as const) {
      if (f[k]) {
        params = params.set(k, f[k].trim());
      }
    }
    return this.unwrap(this.http.get<ApiResponse<GiftOfferingPage>>(`${this.base}/gift-offerings`, { params }));
  }
  getGiftOffering(id: number): Observable<GiftOfferingDetail> {
    return this.get<GiftOfferingDetail>(`/gift-offerings/${id}`);
  }
  recordGiftRefund(id: number, body: GiftRefundInput): Observable<GiftOfferingDetail> {
    return this.post<GiftOfferingDetail>(`/gift-offerings/${id}/refunds`, body);
  }
  getReview(id: number): Observable<ReviewDetail> {
    return this.get<ReviewDetail>(`/payment-reviews/${id}`);
  }
  /** Audited (PAYMENT_REVIEW_RESOLVED); a refund is only recorded, never sent to Razorpay. */
  resolveReview(id: number, body: ResolveReview): Observable<ReviewDetail> {
    return this.post<ReviewDetail>(`/payment-reviews/${id}/resolve`, body);
  }
  markRefundProcessed(id: number, body: { version: number; reference: string | null; processedAt: string; reason: string }): Observable<Refund> {
    return this.post<Refund>(`/refunds/${id}/mark-processed`, body);
  }
  // D9 edits and cancellations: preview first, then apply with the version read

  previewBookingEdit(reference: string, body: BookingEditInput): Observable<ChangePreview> {
    return this.post<ChangePreview>(`/bookings/${encodeURIComponent(reference)}/changes/preview`, body);
  }
  editBooking(reference: string, body: BookingEditInput): Observable<ChangeResult> {
    return this.patch<ChangeResult>(`/bookings/${encodeURIComponent(reference)}`, body);
  }
  previewCancellation(reference: string, body: BookingCancelInput): Observable<ChangePreview> {
    return this.post<ChangePreview>(`/bookings/${encodeURIComponent(reference)}/cancel/preview`, body);
  }
  cancelBooking(reference: string, body: BookingCancelInput): Observable<ChangeResult> {
    return this.post<ChangeResult>(`/bookings/${encodeURIComponent(reference)}/cancel`, body);
  }
  /** Only records a refund made outside the app. */
  recordChangeRefund(reference: string, body: { modificationId: number; refund: RefundInput; reason: string }): Observable<Refund> {
    return this.post<Refund>(`/bookings/${encodeURIComponent(reference)}/refunds`, body);
  }
  /** D6: the two participants are different people. Audited on both bookings. */
  dismissDuplicate(body: { participantId: number; otherParticipantId: number; reason: string }): Observable<void> {
    return this.post<void>('/bookings/duplicates/dismiss', body);
  }
  waiveDifference(modificationId: number, body: { version: number; reason: string }): Observable<Modification> {
    return this.post<Modification>(`/bookings/modifications/${modificationId}/waive`, body);
  }
  recordManualCollection(reference: string, body: ManualCollectionInput): Observable<ManualCollection> {
    return this.post<ManualCollection>(`/bookings/${encodeURIComponent(reference)}/manual-collections`, body);
  }

  // room allocation
  getAllocationQueue(f: AllocationFilters, page: number, size: number): Observable<AllocationQueuePage> {
    let params = new HttpParams().set('show', f.show).set('page', page).set('size', size);
    for (const k of ['pool', 'night', 'q'] as const) {
      if (f[k]) {
        params = params.set(k, f[k]);
      }
    }
    return this.unwrap(this.http.get<ApiResponse<AllocationQueuePage>>(`${this.base}/accommodation/unallocated`, { params }));
  }
  getAllocationRooms(pool: string): Observable<RoomOption[]> {
    return this.unwrap(this.http.get<ApiResponse<RoomOption[]>>(`${this.base}/accommodation/rooms`, { params: { pool } }));
  }
  getRoomOccupancy(roomId: number): Observable<RoomOccupancy> {
    return this.get<RoomOccupancy>(`/rooms/${roomId}/allocations`);
  }
  /** All-or-nothing: every night goes into the room or none does. Audited (ROOM_ALLOCATED). */
  allocateRoom(body: { accommodationNightIds: number[]; roomId: number; note: string | null }): Observable<AllocationView[]> {
    return this.post<AllocationView[]>('/accommodation/allocations', body);
  }
  reassignRoom(id: number, body: { roomId: number; version: number; reason: string }): Observable<AllocationView> {
    return this.patch<AllocationView>(`/accommodation/allocations/${id}`, body);
  }
  releaseRoom(id: number, body: { version: number; reason: string }): Observable<void> {
    return this.unwrap(this.http.delete<ApiResponse<void>>(`${this.base}/accommodation/allocations/${id}`, { body }));
  }

  // notifications
  getNotifications(filter: string, page: number, size: number): Observable<NotificationPage> {
    const params = new HttpParams().set('filter', filter).set('page', page).set('size', size);
    return this.unwrap(this.http.get<ApiResponse<NotificationPage>>(`${this.base}/notifications`, { params }));
  }
  getNotificationCounts(): Observable<NotificationCounts> {
    return this.get<NotificationCounts>('/notifications/counts');
  }
  markNotification(id: number, read: boolean): Observable<NotificationCounts> {
    return this.post<NotificationCounts>(`/notifications/${id}/${read ? 'read' : 'unread'}`, {});
  }
  markAllNotificationsRead(): Observable<{ marked: number }> {
    return this.post<{ marked: number }>('/notifications/read-all', {});
  }
  resolveNotification(id: number, reason: string): Observable<NotificationCounts> {
    return this.post<NotificationCounts>(`/notifications/${id}/resolve`, { reason });
  }

  // settings
  getSettings(): Observable<CampSettings> {
    return this.get<CampSettings>('/settings/camp');
  }
  updateEventSettings(body: EventSettingsUpdate): Observable<CampSettings> {
    return this.unwrap(this.http.patch<ApiResponse<CampSettings>>(`${this.base}/settings/camp`, body));
  }
  updateRegistrationWindow(body: RegistrationWindowUpdate): Observable<CampSettings> {
    return this.unwrap(this.http.put<ApiResponse<CampSettings>>(`${this.base}/settings/camp/registration-window`, body));
  }
  pauseRegistration(reason: string, version: number): Observable<CampSettings> {
    return this.post<CampSettings>('/settings/camp/registration/pause', { reason, version });
  }
  reopenRegistration(reason: string, version: number): Observable<CampSettings> {
    return this.post<CampSettings>('/settings/camp/registration/reopen', { reason, version });
  }
  closeRegistrationPermanently(reason: string, version: number): Observable<CampSettings> {
    return this.post<CampSettings>('/settings/camp/registration/close-permanently', { reason, version, confirm: true });
  }

  // pricing
  getPricing(): Observable<Pricing> {
    return this.get<Pricing>('/pricing');
  }
  updatePricingDraft(body: PricingDraftUpdate): Observable<Pricing> {
    return this.unwrap(this.http.put<ApiResponse<Pricing>>(`${this.base}/pricing/draft`, body));
  }
  publishAndLockPricing(version: number): Observable<Pricing> {
    return this.post<Pricing>('/pricing/publish-lock', { version, confirm: true });
  }

  // accommodation
  getBuildings(): Observable<Building[]> {
    return this.get<Building[]>('/buildings');
  }
  createBuilding(body: BuildingInput): Observable<Building> {
    return this.post<Building>('/buildings', body);
  }
  updateBuilding(id: number, body: BuildingInput): Observable<Building> {
    return this.patch<Building>(`/buildings/${id}`, body);
  }
  createFloor(buildingId: number, body: FloorInput): Observable<Floor> {
    return this.post<Floor>(`/buildings/${buildingId}/floors`, body);
  }
  updateFloor(id: number, body: FloorInput): Observable<Floor> {
    return this.patch<Floor>(`/floors/${id}`, body);
  }
  createRoom(floorId: number, body: RoomInput): Observable<Room> {
    return this.post<Room>(`/floors/${floorId}/rooms`, body);
  }
  updateRoom(id: number, body: RoomInput): Observable<Room> {
    return this.patch<Room>(`/rooms/${id}`, body);
  }
  getInventorySummary(): Observable<InventorySummary> {
    return this.get<InventorySummary>('/inventory/summary');
  }

  // reports (docs/12)
  getReportCatalog(): Observable<ReportCatalog> {
    return this.get<ReportCatalog>('/reports');
  }
  runReport(code: string, filters: ReportFilters): Observable<Report> {
    return this.unwrap(this.http.get<ApiResponse<Report>>(`${this.base}/reports/${encodeURIComponent(code)}`,
      { params: reportParams(filters) }));
  }
  /** CSV or XLSX of exactly what the screen shows; audited on the server (REPORT_EXPORTED). */
  exportReport(code: string, filters: ReportFilters, format: 'xlsx' | 'csv'): Observable<HttpResponse<Blob>> {
    const params = reportParams(filters).set('report', code).set('format', format);
    return this.http.get(`${this.base}/reports/export`, { params, responseType: 'blob', observe: 'response' });
  }

  // emails
  /** BRD §5.9: re-queue a failed email; audited on the server. */
  retryEmail(reference: string, emailId: number): Observable<void> {
    return this.post<void>(`/bookings/${encodeURIComponent(reference)}/emails/${emailId}/retry`, {});
  }

  private get<T>(path: string): Observable<T> {
    return this.unwrap(this.http.get<ApiResponse<T>>(`${this.base}${path}`));
  }
  private post<T>(path: string, body: unknown): Observable<T> {
    return this.unwrap(this.http.post<ApiResponse<T>>(`${this.base}${path}`, body));
  }
  private patch<T>(path: string, body: unknown): Observable<T> {
    return this.unwrap(this.http.patch<ApiResponse<T>>(`${this.base}${path}`, body));
  }
  private unwrap<T>(source: Observable<ApiResponse<T>>): Observable<T> {
    return source.pipe(map((r) => r.data as T));
  }
}

/** Only non-empty filters become query parameters. */
export function bookingParams(f: BookingFilters): HttpParams {
  let p = new HttpParams();
  for (const [k, v] of Object.entries(f)) {
    if (v !== undefined && v !== null && v !== '' && v !== false) {
      p = p.set(k, String(v));
    }
  }
  return p;
}

function reportParams(f: ReportFilters): HttpParams {
  let p = new HttpParams();
  for (const [k, v] of Object.entries(f)) {
    if (v !== undefined && v !== null && String(v).trim() !== '') {
      p = p.set(k, String(v).trim());
    }
  }
  return p;
}
