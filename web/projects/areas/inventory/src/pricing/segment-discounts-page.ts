import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { PriceSettingsResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatInstant
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { formatPercent } from './pricing-rules';
import { type DiscountSegment, SegmentRateDialog, type SegmentRateDialogData } from './segment-rate-dialog';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: PriceSettingsResponse };

const SEGMENTS: readonly DiscountSegment[] = ['SOCIO', 'EMPLEADO', 'INSTITUCIONAL'];

/**
 * "Descuentos por segmento" (UC-INV-027 with `product.read`, UC-INV-028 with `sale_price.update`; V231's rates by segment, R-14 b):
 * the discount rate of SOCIO, EMPLEADO and INSTITUCIONAL with where each applies (BR-SAL-024) and the latest changes with their
 * reason. PUBLICO and ANTERIOR have no rate. "Cambiar tasa" opens the dialog for one segment; after a change the settings are read
 * again. Reached from "Fijación de precios" and from the rail's "Descuentos por segmento".
 */
@Component({
  selector: 'bba-segment-discounts-page',
  imports: [PageHeaderComponent, ButtonComponent, ErrorStateComponent, SpinnerComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'inventory.pricing.settings.title' | translate" [subtitle]="'inventory.pricing.settings.intro' | translate">
      <div meta>
        @if (answer(); as settings) {
          <span class="text-secondary" data-testid="settings-updated">
            {{ 'inventory.pricing.settings.updatedAt' | translate }}:
            {{ settings.updatedAt ? instant(settings.updatedAt) : ('inventory.pricing.settings.never' | translate) }}
          </span>
        }
      </div>
    </bba-page-header>

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.pricing.settings.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as settings) {
          <bba-table data-testid="segment-rates" [label]="'inventory.pricing.settings.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'inventory.pricing.settings.segment' | translate }}</th>
                <th scope="col" class="num">{{ 'inventory.pricing.settings.rate' | translate }}</th>
                <th scope="col">{{ 'inventory.pricing.settings.where' | translate }}</th>
                @if (canSet) {
                  <th scope="col">
                    <span class="sr-only">{{ 'inventory.pricing.list.actions' | translate }}</span>
                  </th>
                }
              </tr>
            </thead>
            <tbody>
              @for (segment of segments; track segment) {
                <tr [attr.data-segment]="segment">
                  <th scope="row">{{ 'inventory.pricing.settings.segments.' + segment | translate }}</th>
                  <td class="num cell-nowrap" data-testid="segment-rate-value">{{ percent(rateOf(settings, segment)) }}</td>
                  <td class="text-secondary">{{ 'inventory.pricing.settings.wheres.' + segment | translate }}</td>
                  @if (canSet) {
                    <td>
                      <bba-button
                        variant="outlined"
                        size="sm"
                        icon="edit"
                        data-testid="change-segment-rate"
                        [disabled]="changing.running()"
                        [label]="'inventory.pricing.settings.change' | translate"
                        (clicked)="change(settings, segment)"
                      />
                    </td>
                  }
                </tr>
              }
            </tbody>
          </bba-table>
          <p class="text-secondary note">{{ 'inventory.pricing.settings.note' | translate }}</p>

          <h2 class="text-card-heading">{{ 'inventory.pricing.settings.historyTitle' | translate }}</h2>
          @if (settings.changes.length === 0) {
            <p class="text-secondary note" data-testid="segment-history-empty">
              {{ 'inventory.pricing.settings.historyEmpty' | translate }}
            </p>
          } @else {
            <bba-table data-testid="segment-history" [label]="'inventory.pricing.settings.historyTitle' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.pricing.settings.when' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.settings.segment' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.settings.before' | translate }}</th>
                  <th scope="col" class="num">{{ 'inventory.pricing.settings.after' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.settings.by' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.settings.reason' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (entry of settings.changes; track entry.id) {
                  <tr>
                    <td class="cell-nowrap">{{ instant(entry.changedAt) }}</td>
                    <th scope="row">{{ 'inventory.pricing.settings.segments.' + entry.segment | translate }}</th>
                    <td class="num cell-nowrap">{{ percent(entry.beforeBp) }}</td>
                    <td class="num cell-nowrap">{{ percent(entry.afterBp) }}</td>
                    <td>{{ entry.changedBy.name }}</td>
                    <td>{{ entry.reason }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .note,
    h2 {
      margin: 0;
    }
  `
})
export class SegmentDiscountsPage implements OnInit {
  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  /** Locked while a rate is changed and the settings read again. */
  protected readonly changing = new ActionLock();
  protected readonly canSet = inject(SessionStore).can('sale_price.update');
  protected readonly segments = SEGMENTS;
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });

  ngOnInit(): void {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', answer: await firstValueFrom(this.api.getPriceSettings()) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected rateOf(settings: PriceSettingsResponse, segment: DiscountSegment): number {
    return segment === 'SOCIO' ? settings.socioBp : segment === 'EMPLEADO' ? settings.empleadoBp : settings.institucionalBp;
  }

  protected percent(bp: number): string {
    return formatPercent(bp);
  }

  protected instant(value: string): string {
    return formatInstant(value);
  }

  protected change(settings: PriceSettingsResponse, segment: DiscountSegment): Promise<void> {
    return runFromTrigger(this.changing, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<SegmentRateDialog, SegmentRateDialogData, PriceSettingsResponse>(SegmentRateDialog, {
            ...dialogSize('sm'),
            data: { segment, rateBp: this.rateOf(settings, segment), version: settings.version },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!saved) return;
      this.toast.success('inventory.pricing.done.settings');
      await this.reload();
    });
  }
}
