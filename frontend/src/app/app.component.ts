import { Component } from '@angular/core';
import { AppShellComponent } from './shared/components/app-shell/app-shell.component';

@Component({
  selector: 'pf-root',
  standalone: true,
  imports: [AppShellComponent],
  template: `<pf-app-shell />`,
})
export class AppComponent {}
