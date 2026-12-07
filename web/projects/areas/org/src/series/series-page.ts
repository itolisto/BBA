import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { Router } from '@angular/router';
import type { NumberSeriesResponse } from '@bba/api';
import { NumApi } from '@bba/api/num';
import { type ApiError, toApiError } from '@bba/core';
import {
  ButtonComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  formatCount,
  todayInGuatemala,
  TableComponent
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; series: NumberSeriesResponse[] };

const MINIMUM_YEAR = 2000;
const MAXIMUM_YEAR = 2999;

/**
 * The number series of one year (UC-NUM-001): for each kind of document, the last number given and how many were. It only reads:
 * a number is taken by the document that needs it. The year is in the URL (`?anio=2026`).
 */
@Component({
  selector: 'bba-series-page',
  imports: [TableComponent, PageHeaderComponent, ButtonComponent, SpinnerComponent, ErrorStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './series-page.html',
  styleUrl: './series-page.scss'
})
export class SeriesPage implements OnInit {
  readonly anio = input<string | undefined>();

  private readonly api = inject(NumApi);
  private readonly router = inject(Router);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly year = computed(() => {
    const parsed = Number(this.anio());
    return Number.isInteger(parsed) && parsed >= MINIMUM_YEAR && parsed <= MAXIMUM_YEAR ? parsed : Number(todayInGuatemala().slice(0, 4));
  });
  protected formatCount = formatCount;
  private generation = 0;

  ngOnInit(): void {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listNumberSeries({ query: { year: this.year() } }));
      if (generation === this.generation) this.load.set({ state: 'ready', series: answer.items });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected goTo(year: number): void {
    void this.router.navigate([], { queryParams: { anio: year }, queryParamsHandling: 'merge' }).then(() => this.reload());
  }
}
