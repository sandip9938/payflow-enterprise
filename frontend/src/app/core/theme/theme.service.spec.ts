import { TestBed } from '@angular/core/testing';
import { beforeEach, describe, expect, it } from 'vitest';
import { ThemeService } from './theme.service';

describe('ThemeService', () => {
  let meta: HTMLMetaElement;

  beforeEach(() => {
    localStorage.clear();
    document.querySelectorAll('meta[name="theme-color"]').forEach((el) => el.remove());
    meta = document.createElement('meta');
    meta.name = 'theme-color';
    meta.content = '#070a12';
    document.head.appendChild(meta);
    TestBed.resetTestingModule();
  });

  it('syncs data-theme attribute and meta theme-color when toggling dark/light', () => {
    const service = TestBed.inject(ThemeService);

    service.setTheme('light');
    expect(document.documentElement.getAttribute('data-theme')).toBe('light');
    expect(meta.getAttribute('content')).toBe('#f4f7fb');

    service.toggle();
    expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
    expect(meta.getAttribute('content')).toBe('#070a12');
  });
});
