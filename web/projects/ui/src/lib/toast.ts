import { Injectable, inject } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { TranslateService } from '@ngx-translate/core';

/** Feedback after an action (components.md): success 5 s, errors 8 s, both with Close. Never the only place for important news. */
@Injectable({ providedIn: 'root' })
export class ToastService {
  private readonly snackBar = inject(MatSnackBar);
  private readonly translate = inject(TranslateService);

  success(key: string, params?: Record<string, unknown>): void {
    this.open(key, params, 5000, 'polite');
  }

  error(key: string, params?: Record<string, unknown>): void {
    this.open(key, params, 8000, 'assertive');
  }

  private open(key: string, params: Record<string, unknown> | undefined, duration: number, politeness: 'polite' | 'assertive'): void {
    this.snackBar.open(this.translate.instant(key, params) as string, this.translate.instant('ui.toast.close') as string, {
      duration,
      politeness
    });
  }
}
