import { ChangeDetectionStrategy, Component, OnInit, computed, inject, input, signal } from '@angular/core';
import type { CashFlowRubroResponse } from '@bba/api';
import { TreApi } from '@bba/api/tre';
import { type ApiError, toApiError } from '@bba/core';
import { ErrorStateComponent, PageHeaderComponent, SpinnerComponent, type TabLink, TabsComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MapTab } from './map-tab';
import { RubrosTab } from './rubros-tab';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CashFlowRubroResponse[] };

const ROUTE = '/tesoreria/rubros-de-flujo';

/**
 * "Rubros de flujo de caja" (UC-TRE-026..031): the catalogue of rubros the cash-flow statement classifies under and the map that says
 * which rubro each account of the chart takes (BR-TRE-017). Two tabs in the URL (`?vista=mapa`), "Rubros" and "Mapa de cuentas". The
 * page holds the catalogue, which both tabs use, and reads it again when either writes. Read with `report.read`; written with
 * `cash_flow_map.update`. The statement's warning about unclassified cash links here (`?vista=mapa&filtro=sin-rubro`).
 */
@Component({
  selector: 'bba-rubros-page',
  imports: [PageHeaderComponent, TabsComponent, SpinnerComponent, ErrorStateComponent, RubrosTab, MapTab, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'treasury.flow.title' | translate" [subtitle]="'treasury.flow.subtitle' | translate" />
    <bba-tabs [label]="'treasury.flow.tabs' | translate" [tabs]="tabs()">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'treasury.flow.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (view() === 'map') {
            <bba-map-tab [rubros]="rubros()" [q]="q()" [filtro]="filtro()" (changed)="reload()" />
          } @else {
            <bba-rubros-tab [rubros]="rubros()" [reload]="readAgain" />
          }
        }
      }
    </bba-tabs>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
  `
})
export class RubrosPage implements OnInit {
  readonly vista = input<string | undefined>();
  readonly q = input<string | undefined>();
  readonly filtro = input<string | undefined>();

  private readonly api = inject(TreApi);
  private readonly translate = inject(TranslateService);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly rubros = computed(() => {
    const state = this.load();
    return state.state === 'ready' ? state.items : [];
  });
  protected readonly view = computed<'rubros' | 'map'>(() => (this.vista() === 'mapa' ? 'map' : 'rubros'));
  protected readonly tabs = computed<TabLink[]>(() => {
    const view = this.view();
    const links: TabLink[] = [
      {
        id: 'rubros',
        label: this.translate.instant('treasury.flow.tab.rubros') as string,
        route: ROUTE,
        queryParams: { vista: null, q: null, filtro: null },
        active: view === 'rubros'
      },
      {
        id: 'map',
        label: this.translate.instant('treasury.flow.tab.map') as string,
        route: ROUTE,
        queryParams: { vista: 'mapa' },
        active: view === 'map'
      }
    ];
    return links;
  });

  /** For the rubros tab, which holds its buttons until the catalogue is read again. */
  protected readonly readAgain = (): Promise<void> => this.reload();

  ngOnInit(): void {
    void this.reload();
  }

  protected async reload(): Promise<void> {
    try {
      const answer = await firstValueFrom(this.api.listCashFlowRubros());
      this.load.set({ state: 'ready', items: answer.items });
    } catch (error) {
      // A tab that is already showing keeps its rows when a re-read fails: the error only replaces the first load.
      if (this.load().state !== 'ready') this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
