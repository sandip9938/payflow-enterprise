import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastService } from '../../core/ui/toast.service';
import { AuditLogsComponent, toUtcIso } from './audit-logs.component';
import { AuditLogResponse } from './models/admin.models';
import { AdminService } from './services/admin.service';

describe('AuditLogsComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('passes filter parameters and renders correlationId in results', () => {
    const entry: AuditLogResponse = {
      id: 'log-1',
      actorUserId: 'actor-1',
      actorRole: 'ROLE_ADMIN',
      action: 'ACCOUNT_STATUS_CHANGED',
      entityType: 'ACCOUNT',
      entityId: 'acct-1',
      correlationId: 'corr-xyz-999',
      ipAddress: '127.0.0.1',
      metadata: '{"status":"FROZEN"}',
      createdAt: '2027-01-02T12:10:00Z',
    };
    const listAuditLogs = vi.fn(() =>
      of({
        content: [entry],
        page: 0,
        size: 20,
        totalElements: 1,
        totalPages: 1,
        first: true,
        last: true,
        hasNext: false,
        hasPrevious: false,
      })
    );

    TestBed.configureTestingModule({
      imports: [AuditLogsComponent],
      providers: [
        { provide: AdminService, useValue: { listAuditLogs } },
        { provide: ToastService, useValue: { show: vi.fn() } },
      ],
    });

    const fixture = TestBed.createComponent(AuditLogsComponent);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('corr-xyz-999');

    const comp = fixture.componentInstance;
    comp.action = 'ACCOUNT_STATUS_CHANGED';
    comp.entityType = 'ACCOUNT';
    comp.correlationId = 'corr-xyz-999';
    comp.applyFilters();

    expect(listAuditLogs).toHaveBeenLastCalledWith(
      expect.objectContaining({
        action: 'ACCOUNT_STATUS_CHANGED',
        entityType: 'ACCOUNT',
        correlationId: 'corr-xyz-999',
        page: 0,
        size: 20,
      })
    );
  });

  it('normalizes datetime-local values to valid UTC ISO-8601 strings', () => {
    expect(toUtcIso('2027-01-02T12:30')).toBe('2027-01-02T12:30:00Z');
    expect(toUtcIso('2027-01-02T12:30:45')).toBe('2027-01-02T12:30:45Z');
    expect(toUtcIso('2027-01-02T12:30:45Z')).toBe('2027-01-02T12:30:45Z');
    expect(toUtcIso('   ')).toBeUndefined();
  });
});
