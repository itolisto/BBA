import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { RouterLink } from '@angular/router';
import type { AuthorisationMatrixResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LimitDialog, type LimitDialogData } from './limit-dialog';
import { runFromTrigger } from '../run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; matrix: AuthorisationMatrixResponse };

/**
 * "Matriz de autorización" (UC-ASO-013): the five seats of the association (Presidencia, Vicepresidencia, Tesorería, Gerencia and
 * Junta), the permission each holds and the people who hold it, and who approves a credit: the Gerencia up to the limit,
 * inclusive; the Junta above it (BR-ASO-016, BR-ASO-033). A seat with no officer says so. Only who holds `association_policy.update`
 * (the Board) sees "Cambiar límite" (UC-ASO-014).
 */
@Component({
  selector: 'bba-matrix-page',
  imports: [
    PageHeaderComponent,
    RouterLink,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    TableComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.matrix.title' | translate" [subtitle]="'association.matrix.subtitle' | translate">
      <div actions>
        @if (session.can('association_policy.update') && matrix()) {
          <bba-button
            variant="filled"
            icon="edit"
            data-testid="change-limit"
            [label]="'association.matrix.change' | translate"
            [disabled]="dialogLock.running()"
            (clicked)="changeLimit()"
          />
        }
      </div>
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.matrix.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (matrix(); as m) {
          <bba-card [heading]="'association.matrix.limitHeading' | translate">
            <bba-key-value data-testid="limit" [items]="limit()" />
            <p class="text-secondary routing" data-testid="routing">
              {{
                (m.limit.amount === 0 ? 'association.matrix.routingZero' : 'association.matrix.routing')
                  | translate: { limit: money(m.limit.amount) }
              }}
            </p>
          </bba-card>

          <bba-card [heading]="'association.matrix.seats' | translate">
            <bba-table data-testid="seats" [label]="'association.matrix.seats' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'association.matrix.columns.seat' | translate }}</th>
                  <th scope="col">{{ 'association.matrix.columns.permission' | translate }}</th>
                  @if (showCodes()) {
                    <th scope="col" class="hide-sm">{{ 'association.matrix.columns.code' | translate }}</th>
                  }
                  <th scope="col">{{ 'association.matrix.columns.officers' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (seat of m.seats; track seat.seat) {
                  <tr [attr.data-seat]="seat.seat">
                    <th scope="row">{{ 'association.matrix.seat.' + seat.seat | translate }}</th>
                    <td>{{ 'association.matrix.permission.' + seat.seat | translate }}</td>
                    @if (showCodes()) {
                      <td class="mono hide-sm" data-testid="seat-code">{{ seat.code }}</td>
                    }
                    <td data-testid="officers">
                      @if (seat.officers.length === 0) {
                        <span class="text-secondary">{{ 'association.matrix.noOfficer' | translate }}</span>
                      } @else {
                        {{ names(seat.officers) }}
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
            <p class="text-secondary routing">
              {{ 'association.matrix.officersNote' | translate }}
              @if (session.can('user.read')) {
                <a class="link" data-testid="users-link" routerLink="/usuarios">{{ 'association.matrix.usersLink' | translate }}</a>
              }
            </p>
          </bba-card>
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .routing {
      margin: var(--space-3) 0 0;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class MatrixPage {
  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  protected readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  /** The permission codes are for who administers or audits the profiles (UX-6, like Perfiles y permisos). */
  protected readonly showCodes = computed(() => this.session.can('profile.read') || this.session.can('audit.read'));
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly matrix = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.matrix : null;
  });
  protected readonly limit = computed<KeyValueItem[]>(() => {
    const m = this.matrix();
    if (!m) return [];
    const t = (key: string) => this.translate.instant(`association.matrix.${key}`) as string;
    return [
      { label: t('limit.amount'), value: this.money(m.limit.amount), mono: true },
      { label: t('limit.act'), value: m.limit.reference ?? null },
      { label: t('limit.setAt'), value: m.limit.setAt ? formatInstant(m.limit.setAt) : null }
    ];
  });

  constructor() {
    void this.reload();
  }

  protected money(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected names(officers: readonly { readonly name: string }[]): string {
    return officers.map((officer) => officer.name).join(', ');
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', matrix: await firstValueFrom(this.api.getAssociationMatrix()) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-ASO-014. */
  protected async changeLimit(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<LimitDialog, LimitDialogData, AuthorisationMatrixResponse>(LimitDialog, {
            ...dialogSize('sm'),
            data: { matrix: this.matrix()! },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('association.matrix.dialog.saved');
      await this.reload();
    });
  }
}
