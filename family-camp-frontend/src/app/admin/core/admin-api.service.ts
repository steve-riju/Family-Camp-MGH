import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, map } from 'rxjs';

import { environment } from '../../../environments/environment';
import { ApiResponse } from '../../core/api/api-response';
import {
  Building,
  BuildingInput,
  CampSettings,
  DashboardSummary,
  EventSettingsUpdate,
  Floor,
  FloorInput,
  InventorySummary,
  Pricing,
  PricingDraftUpdate,
  RegistrationWindowUpdate,
  Room,
  RoomInput,
} from './admin.models';

/** Typed client for /api/v1/admin. The backend enforces every rule; this only transports. */
@Injectable({ providedIn: 'root' })
export class AdminApiService {
  private readonly http = inject(HttpClient);
  private readonly base = `${environment.apiBaseUrl}/admin`;

  // dashboard
  getDashboardSummary(): Observable<DashboardSummary> {
    return this.get<DashboardSummary>('/dashboard/summary');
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
