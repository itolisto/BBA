import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { IntegrationsStatusResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { type ApiError, OriginNav, toApiError } from '@bba/core';
import {
  CardComponent,
  ErrorStateComponent,
  InfoTipComponent,
  KpiTileComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  formatDate,
  formatInstant
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { shownRate, statementMonth } from './centre-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; status: IntegrationsStatusResponse };

/**
 * "Centro de integraciones" (UC-INT-015, `/integraciones/centro`, BR-INT-011): one read-only figure set per connection, each card
 * linking to its screen. A card the session may not read is not in the answer and not on the page; every session has the Banguat card.
 * It acts on nothing: the FEL worker retries on its own.
 */
@Component({
  selector: 'bba-integrations-centre-page',
  imports: [
    PageHeaderComponent,
    CardComponent,
    KpiTileComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    RouterLink,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'integrations.centre.title' | translate" [subtitle]="'integrations.centre.subtitle' | translate" />
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'integrations.centre.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @let status = $any(load()).status;
        <div class="cards">
          @if (status.fel; as fel) {
            <bba-card [heading]="'integrations.centre.fel.title' | translate" data-testid="card-fel">
              <div meta>
                <bba-status-tag
                  data-testid="fel-connection"
                  [tone]="fel.connection === 'CONNECTED' ? 'success' : fel.connection === 'SIMULATED' ? 'info' : 'neutral'"
                  [label]="'integrations.centre.fel.connection.' + fel.connection | translate"
                />
                @if (fel.connection === 'SIMULATED') {
                  <bba-info-tip
                    text="integrations.centre.fel.tip.simulated"
                    [topic]="'integrations.centre.fel.connection.SIMULATED' | translate"
                  />
                }
              </div>
              <div class="tiles">
                <bba-kpi-tile
                  data-testid="fel-pending"
                  [label]="'integrations.centre.fel.pending' | translate"
                  [value]="'' + fel.pending"
                />
                <bba-kpi-tile
                  data-testid="fel-cancellation"
                  [label]="'integrations.centre.fel.cancellation' | translate"
                  [value]="'' + fel.cancellationPending"
                />
                <bba-kpi-tile
                  data-testid="fel-rejected"
                  [label]="'integrations.centre.fel.rejected' | translate"
                  [value]="'' + fel.rejected"
                  [caption]="'integrations.centre.fel.rejectedCaption' | translate: { days: fel.rejectedDays }"
                />
              </div>
              <a footer class="link" data-testid="fel-link" routerLink="/integraciones/cola-fel" [state]="origin.from()">{{
                'integrations.centre.fel.open' | translate
              }}</a>
            </bba-card>
          }
          @if (status.dte; as dte) {
            <bba-card [heading]="'integrations.centre.dte.title' | translate" data-testid="card-dte">
              <p class="caption text-secondary">
                {{ 'integrations.centre.dte.alerts' | translate: { count: dte.alertBatchCount, days: dte.alertWindowDays } }}
              </p>
              @if (dte.latestBatches.length === 0) {
                <p data-testid="dte-empty">{{ 'integrations.centre.dte.none' | translate }}</p>
              } @else {
                <ul class="rows" data-testid="dte-batches">
                  @for (batch of dte.latestBatches; track batch.batchId) {
                    <li>
                      <a class="link" [routerLink]="['/integraciones/dte-recibidos', batch.batchId]" [state]="origin.from()">{{
                        batch.fileName
                      }}</a>
                      <span class="caption text-secondary">
                        {{ instant(batch.importedAt) }} · {{ 'integrations.centre.dte.rows' | translate: { count: batch.rowCount } }}
                      </span>
                    </li>
                  }
                </ul>
              }
              <a footer class="link" data-testid="dte-link" routerLink="/integraciones/dte-recibidos" [state]="origin.from()">{{
                'integrations.centre.dte.open' | translate
              }}</a>
            </bba-card>
          }
          @if (status.statements; as statements) {
            <bba-card [heading]="'integrations.centre.statements.title' | translate" data-testid="card-statements">
              @if (statements.accounts.length === 0) {
                <p data-testid="statements-empty">{{ 'integrations.centre.statements.none' | translate }}</p>
              } @else {
                <ul class="rows" data-testid="statements-accounts">
                  @for (account of statements.accounts; track account.bankAccountId) {
                    <li>
                      <span
                        >{{ account.name }} <span class="caption text-secondary">· {{ account.bankName }}</span></span
                      >
                      @if (month(account.year, account.month); as shown) {
                        <span class="caption">
                          {{ shown }} · {{ 'integrations.centre.statements.status.' + account.status | translate }}
                        </span>
                      } @else {
                        <span class="caption text-secondary">{{ 'integrations.centre.statements.noStatement' | translate }}</span>
                      }
                    </li>
                  }
                </ul>
              }
              <a footer class="link" data-testid="statements-link" routerLink="/tesoreria/conciliacion" [state]="origin.from()">{{
                'integrations.centre.statements.open' | translate
              }}</a>
            </bba-card>
          }
          <bba-card [heading]="'integrations.centre.banguat.title' | translate" data-testid="card-banguat">
            <div class="tiles">
              @if (status.banguat.latest; as latest) {
                <bba-kpi-tile
                  data-testid="banguat-latest"
                  [label]="'integrations.centre.banguat.latest' | translate"
                  [value]="'Q ' + rate(latest.rate)"
                  [caption]="date(latest.rateDate) + ' · ' + ('integrations.centre.sources.' + latest.source | translate)"
                />
              } @else {
                <bba-kpi-tile
                  data-testid="banguat-latest"
                  [label]="'integrations.centre.banguat.latest' | translate"
                  value="—"
                  [caption]="'integrations.centre.banguat.noRate' | translate"
                />
              }
              <bba-kpi-tile
                data-testid="banguat-fetch"
                [label]="'integrations.centre.banguat.fetch' | translate"
                [value]="status.banguat.lastFetch ? instant(status.banguat.lastFetch) : '—'"
              >
                @if (!status.banguat.lastFetch) {
                  <bba-status-tag
                    tone="neutral"
                    data-testid="banguat-not-connected"
                    [label]="'integrations.centre.notConnected' | translate"
                  />
                }
              </bba-kpi-tile>
            </div>
            <a footer class="link" data-testid="banguat-link" routerLink="/contabilidad/tipos-de-cambio" [state]="origin.from()">{{
              'integrations.centre.banguat.open' | translate
            }}</a>
          </bba-card>
        </div>
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .cards {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(26rem, 100%), 1fr));
      gap: var(--space-4);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(10rem, 100%), 1fr));
      gap: var(--space-3);
    }
    .rows {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .rows li {
      display: flex;
      flex-wrap: wrap;
      justify-content: space-between;
      gap: var(--space-2);
    }
  `
})
export class IntegrationsCentrePage implements OnInit {
  private readonly api = inject(IntApi);
  protected readonly origin = inject(OriginNav);
  protected readonly load = signal<Load>({ state: 'loading' });

  ngOnInit(): void {
    void this.reload();
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected rate(rate: string): string {
    return shownRate(rate);
  }

  protected month(year: number | null | undefined, month: number | null | undefined): string | null {
    return statementMonth(year, month);
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', status: await firstValueFrom(this.api.getIntegrationsStatus()) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
