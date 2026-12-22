import { OriginNav } from '@bba/core';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { PendingResponse } from '@bba/api';
import { CardComponent, ErrorStateComponent, SpinnerComponent, formatCount, formatDate, formatInstant } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DashboardsApi } from '../dashboards/dashboards-api';
import { plural } from '../dashboards/figures';
import { batchLink, olderBatchesLink, othersWaiting, pendingLink, shownLines } from '../dashboards/links';
import { Loader } from '../shared/loader';

/**
 * The card "Por atender" (UC-REP-004), the body of its own page since ADR-0024 (whose title names it, so there the card has no
 * heading): each line the person can act on whose count is above 0, its count and the
 * list it opens; "{n} esperan a otra persona" when segregation of duties keeps some from them; the received DTEs' batches one by one
 * with the import list for the batches before the 90-day window. Loaded by its own request, so it never holds up the tiles.
 */
@Component({
  selector: 'bba-pending-card',
  imports: [CardComponent, SpinnerComponent, ErrorStateComponent, RouterLink, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card data-testid="pending" [heading]="showHeading() ? ('reporting.pending.heading' | translate) : null">
      @switch (loader.load().state) {
        @case ('loading') {
          <bba-spinner [compact]="true" [label]="'reporting.pending.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [compact]="true" [error]="$any(loader.load()).error" (retry)="reload()" />
        }
        @case ('ready') {
          @if (lines().length === 0) {
            <p class="nothing" data-testid="pending-nothing">{{ 'reporting.pending.nothing' | translate }}</p>
          } @else {
            @if (total() > 0) {
              <p class="note total" data-testid="pending-total">
                {{ 'reporting.pending.total.' + plural(total()) | translate: { count: count(total()) } }}
              </p>
            }
            <ul class="lines">
              @for (line of lines(); track line.kind) {
                @let target = link(line);
                <li [attr.data-kind]="line.kind">
                  <div class="line">
                    <a
                      class="link"
                      data-testid="pending-link"
                      [state]="origin.from()"
                      [routerLink]="target.route"
                      [queryParams]="target.query"
                      >{{ 'reporting.pending.kind.' + line.kind | translate }}</a
                    >
                    <span class="count mono" data-testid="pending-count">{{ count(line.count) }}</span>
                  </div>
                  @if (line.oldest; as oldest) {
                    <p class="note" data-testid="pending-oldest">{{ 'reporting.pending.oldest' | translate: { date: date(oldest) } }}</p>
                  }
                  @if (others(line); as others) {
                    <p class="note" data-testid="pending-others">
                      {{ 'reporting.pending.othersWaiting.' + plural(others) | translate: { count: count(others) } }}
                    </p>
                  }
                  @if (line.batches?.length) {
                    <ul class="batches" [attr.aria-label]="'reporting.pending.batches' | translate">
                      @for (batch of line.batches; track batch.id) {
                        @let batchTarget = batchLink(batch);
                        <li>
                          <a
                            class="link minor"
                            data-testid="pending-batch"
                            [state]="origin.from()"
                            [routerLink]="batchTarget.route"
                            [queryParams]="batchTarget.query"
                            >{{ 'reporting.pending.batch' | translate: { date: instant(batch.importedAt), count: count(batch.alerts) } }}</a
                          >
                        </li>
                      }
                    </ul>
                  }
                  @if (line.kind === 'DTE_ALERTS' && line.since) {
                    @let older = olderBatchesLink(line.since);
                    <a
                      class="link minor older"
                      data-testid="pending-older-batches"
                      [state]="origin.from()"
                      [routerLink]="older.route"
                      [queryParams]="older.query"
                      >{{ 'reporting.pending.olderBatches' | translate: { date: date(line.since) } }}</a
                    >
                  }
                </li>
              }
            </ul>
          }
        }
      }
    </bba-card>
  `,
  styles: `
    :host {
      display: block;
    }
    .lines,
    .batches {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin: 0;
      padding: 0;
      list-style: none;
    }
    .batches {
      gap: var(--space-1);
      margin-top: var(--space-2);
      padding-left: var(--space-4);
    }
    .line {
      display: flex;
      align-items: baseline;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .link {
      overflow-wrap: anywhere;
    }
    .link.minor {
      font-weight: var(--font-weight-regular);
      font-size: var(--font-size-caption);
    }
    .count {
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .older {
      display: inline-block;
      margin-top: var(--space-2);
    }
    .note,
    .nothing {
      margin: 0;
      color: var(--text-secondary);
    }
    .note {
      font-size: var(--font-size-caption);
    }
    .total {
      margin-bottom: var(--space-3);
    }
  `
})
export class PendingCardComponent {
  protected readonly origin = inject(OriginNav);
  readonly showHeading = input(true);
  private readonly api = inject(DashboardsApi);

  protected readonly loader = new Loader<PendingResponse>();
  protected readonly lines = computed(() => shownLines(this.loader.data?.lines ?? []));
  /** UC-REP-004 `total`: the lines that wait for a decision, without the warnings (UX-53). */
  protected readonly total = computed(() => this.loader.data?.total ?? 0);
  protected readonly link = pendingLink;
  protected readonly batchLink = batchLink;
  protected readonly olderBatchesLink = olderBatchesLink;
  protected readonly others = othersWaiting;
  protected readonly plural = plural;

  constructor() {
    void this.reload();
  }

  protected reload(): Promise<void> {
    return this.loader.run(() => firstValueFrom(this.api.pending()));
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected instant(iso: string): string {
    return formatInstant(iso).slice(0, 10);
  }
}
