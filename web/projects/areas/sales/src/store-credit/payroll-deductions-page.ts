import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { PageHeaderComponent, type TabLink, TabsComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { MatrixTab } from './matrix-tab';
import { BatchTab } from './batch-tab';
import { LedgerTab } from './ledger-tab';
import { PlansTab } from './plans-tab';

type View = 'planes' | 'matriz' | 'condensado' | 'cedula';
const VIEWS: readonly View[] = ['planes', 'matriz', 'condensado', 'cedula'];
export const PAYROLL_DEDUCTIONS_ROUTE = '/ventas/descuentos-por-planilla';
/** Every query parameter a tab reads: a tab's link clears the others' so a filter never follows the user into another tab. */
const CLEARED = { mes: null, estado: null, cliente: null, orden: null, pagina: null, version: null } as const;

/**
 * "Descuentos por planilla" (UC-SAL-049..059, UC-CLI-026..033; V270 build, slices A1 and A2; V270's `PlanillaBBA`): four tabs in
 * `?vista=`, all behind `store_credit.read` (the route's permission; what each does is gated by its own codes inside).
 * "Planes por factura" (the default) lists each associate's credit sale on the store-credit path with its split, its plan and its
 * schedule; "Matriz general de cuotas" holds the versions of the instalment matrix, prepared by one person and approved by another;
 * "Condensado para RR. HH." is the month's batch (preview, holds, workbook, return, application, history); "Cédula analítica" is
 * one associate's ledger.
 */
@Component({
  selector: 'bba-payroll-deductions-page',
  imports: [PageHeaderComponent, TabsComponent, PlansTab, MatrixTab, BatchTab, LedgerTab, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'navy-workspace' },
  template: `
    <bba-page-header [title]="'sales.storeCredit.title' | translate" [subtitle]="'sales.storeCredit.subtitle' | translate" />
    <bba-tabs [label]="'sales.storeCredit.title' | translate" [tabs]="tabs()">
      @switch (view()) {
        @case ('planes') {
          <bba-store-credit-plans-tab [mes]="mes()" [estado]="estado()" [cliente]="cliente()" [orden]="orden()" [pagina]="pagina()" />
        }
        @case ('matriz') {
          <bba-store-credit-matrix-tab [version]="version()" />
        }
        @case ('condensado') {
          <bba-store-credit-batch-tab [mes]="mes()" [estado]="estado()" />
        }
        @case ('cedula') {
          <bba-store-credit-ledger-tab [mes]="mes()" [cliente]="cliente()" />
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
export class PayrollDeductionsPage {
  readonly vista = input<string | undefined>();
  readonly mes = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly cliente = input<string | undefined>();
  readonly orden = input<string | undefined>();
  readonly pagina = input<string | undefined>();
  readonly version = input<string | undefined>();

  private readonly translate = inject(TranslateService);

  protected readonly view = computed<View>(() => {
    const view = this.vista() as View | undefined;
    return view && VIEWS.includes(view) ? view : 'planes';
  });

  protected readonly tabs = computed<TabLink[]>(() =>
    VIEWS.map((view) => ({
      id: view,
      label: this.translate.instant(`sales.storeCredit.tabs.${view}`) as string,
      route: PAYROLL_DEDUCTIONS_ROUTE,
      queryParams: { ...CLEARED, vista: view === 'planes' ? null : view },
      active: this.view() === view
    }))
  );
}
