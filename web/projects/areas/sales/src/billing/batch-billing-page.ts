import { ChangeDetectionStrategy, Component, computed, inject, input, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { ExtraServiceResponse, GenerateResponse } from '@bba/api';
import { SessionStore } from '@bba/core';
import { ButtonComponent, PageHeaderComponent, type TabLink, TabsComponent, ToastService, dialogSize } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { monthOf } from '../billing-rules';
import { BillsTab } from './bills-tab';
import { CoverageTab } from './coverage-tab';
import { ExtraDialog, type ExtraDialogData } from './extra-dialog';
import { ExtrasTab } from './extras-tab';
import { GenerateDialog } from './generate-dialog';

type View = 'cobertura' | 'pre-facturas' | 'servicios-adicionales';
const VIEWS: readonly View[] = ['cobertura', 'pre-facturas', 'servicios-adicionales'];
export const BATCH_BILLING_ROUTE = '/ventas/facturacion-masiva';
/** Every query parameter a tab reads: a tab's link clears the others' so a filter never follows the user into another tab. */
const CLEARED = { estado: null, lote: null, desde: null, hasta: null, pagina: null } as const;

/**
 * "Facturación masiva" (UC-BIL-012, UC-BIL-013, UC-BIL-005, UC-BIL-002; slice 21a; V231's `menu49`): three tabs in `?vista=`.
 * "Cobertura" (the default) shows each contract's posts against the hours payroll verified; "Pre-facturas" lists the pre-invoices
 * with their batch, status and period filters (`?estado=BORRADOR` is the reviewer's tray "Por revisar", where "Por atender" leads),
 * "Generar pre-facturas" for `billing.prepare` and "Revisar seleccionadas" for `billing.review`; "Servicios adicionales" lists the
 * extra services asked by the customers, "Nuevo servicio adicional" and their cancellation for `billing.prepare`. The emission is
 * slice 21b's (UC-BIL-010): no "Emitir" here yet.
 */
@Component({
  selector: 'bba-batch-billing-page',
  imports: [PageHeaderComponent, TabsComponent, ButtonComponent, CoverageTab, BillsTab, ExtrasTab, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'sales.billing.title' | translate" [subtitle]="'sales.billing.subtitle' | translate">
      <div actions>
        @if (canPrepare) {
          @if (view() === 'servicios-adicionales') {
            <bba-button
              variant="filled"
              icon="add"
              data-testid="new-extra"
              [label]="'sales.billing.extras.new' | translate"
              (clicked)="newExtra(null)"
            />
          } @else {
            <bba-button
              variant="filled"
              icon="add"
              data-testid="generate-bills"
              [label]="'sales.billing.generate.open' | translate"
              (clicked)="generate()"
            />
          }
        }
      </div>
    </bba-page-header>
    <bba-tabs [label]="'sales.billing.title' | translate" [tabs]="tabs()">
      @switch (view()) {
        @case ('cobertura') {
          <bba-billing-coverage-tab [desde]="desde()" [hasta]="hasta()" (addExtra)="newExtra($event)" />
        }
        @case ('pre-facturas') {
          <bba-billing-bills-tab
            [estado]="estado()"
            [lote]="lote()"
            [desde]="desde()"
            [hasta]="hasta()"
            [pagina]="pagina()"
            [generated]="generated()"
            (dismissGenerated)="generated.set(null)"
          />
        }
        @case ('servicios-adicionales') {
          <bba-billing-extras-tab [estado]="estado()" [desde]="desde()" [hasta]="hasta()" [pagina]="pagina()" [refresh]="extrasRefresh()" />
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
export class BatchBillingPage {
  readonly vista = input<string | undefined>();
  readonly estado = input<string | undefined>();
  readonly lote = input<string | undefined>();
  readonly desde = input<string | undefined>();
  readonly hasta = input<string | undefined>();
  readonly pagina = input<string | undefined>();

  private readonly session = inject(SessionStore);
  private readonly dialog = inject(MatDialog);
  private readonly router = inject(Router);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);

  protected readonly canPrepare = this.session.can('billing.prepare');
  /** The last generation's answer, shown above the list until dismissed (UC-BIL-004 A4: its skipped contracts with their reasons). */
  protected readonly generated = signal<GenerateResponse | null>(null);
  /** Bumped after a record, so the extras' list reads again even when the URL does not move. */
  protected readonly extrasRefresh = signal(0);

  protected readonly view = computed<View>(() => {
    const view = this.vista() as View | undefined;
    return view && VIEWS.includes(view) ? view : 'cobertura';
  });

  protected readonly tabs = computed<TabLink[]>(() =>
    VIEWS.map((view) => ({
      id: view,
      label: this.translate.instant(`sales.billing.tabs.${view}`) as string,
      route: BATCH_BILLING_ROUTE,
      queryParams: { ...CLEARED, vista: view === 'cobertura' ? null : view },
      active: this.view() === view
    }))
  );

  protected generate(): void {
    this.dialog
      .open(GenerateDialog, { ...dialogSize('md') })
      .afterClosed()
      .subscribe((answer?: GenerateResponse) => {
        if (!answer) return;
        this.generated.set(answer);
        if (answer.batch) this.toast.success('sales.billing.generate.done', { number: answer.batch.number, count: answer.batch.bills });
        void this.router.navigate([BATCH_BILLING_ROUTE], {
          queryParams: { vista: 'pre-facturas', ...(answer.batch ? { lote: answer.batch.id } : {}) }
        });
      });
  }

  /** UC-BIL-001, and its A1 from a post's row of "Cobertura" (the contract and post chosen, the day within the range read). */
  protected newExtra(preset: ExtraDialogData | null): void {
    this.dialog
      .open(ExtraDialog, { ...dialogSize('md'), data: preset ?? {} })
      .afterClosed()
      .subscribe((extra?: ExtraServiceResponse) => {
        if (!extra) return;
        this.toast.success('sales.billing.extras.recorded', { reference: extra.reference });
        const month = monthOf(extra.workDate);
        this.extrasRefresh.update((n) => n + 1);
        void this.router.navigate([BATCH_BILLING_ROUTE], {
          queryParams: { vista: 'servicios-adicionales', desde: month?.from ?? null, hasta: month?.to ?? null }
        });
      });
  }
}
