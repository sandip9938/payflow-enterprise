import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { SkeletonComponent } from './skeleton.component';

describe('SkeletonComponent', () => {
  beforeEach(() => TestBed.resetTestingModule());

  it('renders accessible aria-busy table rows matching requested count', () => {
    TestBed.configureTestingModule({ imports: [SkeletonComponent] });
    const fixture = TestBed.createComponent(SkeletonComponent);
    fixture.componentInstance.variant = 'table';
    fixture.componentInstance.rows = 4;
    fixture.componentInstance.label = 'Loading ledger entries';
    fixture.detectChanges();

    const status = fixture.nativeElement.querySelector('[role="status"]') as HTMLElement;
    expect(status).not.toBeNull();
    expect(status.getAttribute('aria-busy')).toBe('true');
    expect(status.getAttribute('aria-label')).toBe('Loading ledger entries');
    expect(fixture.nativeElement.querySelectorAll('.sk-table-row').length).toBe(4);
  });
});
