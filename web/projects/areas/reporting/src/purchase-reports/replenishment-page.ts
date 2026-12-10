import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { BranchRef, ReplenishmentResponse } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import {
  EmptyStateComponent,
  ErrorStateComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  formatCount,
  formatDate,
  formatMoney,
  formatQuantity
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { Loader } from '../shared/loader';
import { type CsvRequest, ReportHeaderComponent } from '../shared/report-header';
import { chosenBranch } from './purchase-reports';

/**
 * "Reabastecimiento" (UC-INV-037, BR-INV-034): a branch's goods that need buying, with their stock, what open orders still bring,
 * the net sales of the last 90 days and the suggestion in base units and in purchase presentations; a low item is tagged. The
 * branch is in the URL (`?sucursal=<id>`), the first by code by default; the branches come from the stock's answer (a buyer holds
 * no `dimension.read`). "Descargar CSV" is the same request as a file. Nothing is created: no purchase order (decision 9).
 */
@Component({
  selector: 'bba-replenishment-page',
  imports: [
    ReportHeaderComponent,
    SelectComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { class: 'print-landscape' },
  templateUrl: './replenishment-page.html',
  styleUrl: './purchase-reports.scss'
})
export class ReplenishmentPage implements OnInit {
  readonly sucursal = input<string | undefined>();

  private readonly api = inject(InvApi);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);

  protected readonly branches = new Loader<BranchRef[]>();
  protected readonly loader = new Loader<ReplenishmentResponse>();
  protected readonly answer = computed(() => this.loader.data);
  protected readonly branchControl = new FormControl<string | null>(null);
  private readonly branchList = signal<BranchRef[]>([]);
  protected readonly branch = computed(() => chosenBranch(this.branchList(), this.sucursal()));
  protected readonly branchOptions = computed<SelectOption[]>(() =>
    [...this.branchList()]
      .sort((one, other) => one.code.localeCompare(other.code))
      .map((branch) => ({ value: branch.id, label: `${branch.code} ${branch.name}` }))
  );
  protected readonly csv = computed<CsvRequest | null>(() => {
    const branch = this.branch();
    return branch && this.answer()
      ? { path: '/api/v1/replenishment', query: { branchId: branch.id }, fileName: `reabastecimiento-${branch.code}` }
      : null;
  });
  protected readonly rangeText = computed(() => {
    const answer = this.answer();
    return answer
      ? (this.translate.instant('reporting.replenishment.range', {
          branch: `${answer.branch.code} ${answer.branch.name}`,
          date: formatDate(answer.asOf),
          days: answer.salesDays
        }) as string)
      : '';
  });
  protected readonly formatQuantity = formatQuantity;
  protected readonly formatCount = formatCount;
  protected readonly formatMoney = formatMoney;

  constructor() {
    effect(() => this.branchControl.setValue(this.branch()?.id ?? null, { emitEvent: false }));
    effect(() => {
      if (this.branch()) untracked(() => void this.reload());
    });
  }

  ngOnInit(): void {
    this.branchControl.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe((value) => {
      if (value) void this.router.navigate([], { queryParams: { sucursal: value }, queryParamsHandling: 'merge' });
    });
    void this.loadBranches();
  }

  protected async loadBranches(): Promise<void> {
    await this.branches.run(async () => (await firstValueFrom(this.api.getStock({ query: { size: 1 } }))).branches);
    // The active branches only (UC-INV-037 step 1); an inactive one's replenishment is still read from a link with its id.
    this.branchList.set((this.branches.data ?? []).filter((branch) => branch.active));
  }

  protected async reload(): Promise<void> {
    const branch = this.branch();
    if (!branch) return;
    await this.loader.run(() => firstValueFrom(this.api.getReplenishment({ query: { branchId: branch.id } })));
  }

  /** A quantity in thousandths of the base unit, with the unit. */
  protected units(thousandths: number, unit: string): string {
    return `${formatQuantity(thousandths)} ${unit}`;
  }
}
