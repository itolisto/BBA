import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, effect, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { DimApi } from '@bba/api/dim';
import { SessionStore } from '@bba/core';
import { type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

/** The four dimension filters of a book or statement (BR-FIN-016) as the URL carries them: a value's id, or null for "Todas". */
export interface DimensionParams {
  readonly region: string | null;
  readonly sucursal: string | null;
  readonly centro: string | null;
  readonly linea: string | null;
}

/** What a page's query takes: the API's own names, only for ids that look like one (the API refuses the rest). */
export interface DimensionQuery {
  readonly regionId?: string;
  readonly branchId?: string;
  readonly costCenterId?: string;
  readonly businessLineId?: string;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const PAGE_SIZE = 200;

type Kind = 'regions' | 'branches' | 'cost-centers' | 'business-lines';
const KINDS: readonly { readonly kind: Kind; readonly param: keyof DimensionParams }[] = [
  { kind: 'regions', param: 'region' },
  { kind: 'branches', param: 'sucursal' },
  { kind: 'cost-centers', param: 'centro' },
  { kind: 'business-lines', param: 'linea' }
];

function id(value: string | null | undefined): string | undefined {
  return value && UUID.test(value) ? value : undefined;
}

/** The URL's filters as the report's query: the ids that are ids, under the API's names. */
export function dimensionQuery(params: DimensionParams): DimensionQuery {
  const query: { -readonly [K in keyof DimensionQuery]: DimensionQuery[K] } = {};
  const [region, branch, costCenter, businessLine] = [id(params.region), id(params.sucursal), id(params.centro), id(params.linea)];
  if (region) query.regionId = region;
  if (branch) query.branchId = branch;
  if (costCenter) query.costCenterId = costCenter;
  if (businessLine) query.businessLineId = businessLine;
  return query;
}

/**
 * "Región", "Sucursal", "Centro de costo" and "Línea de negocio" of a book or statement (BR-FIN-016, UC-FIN-001, UC-FIN-002,
 * UC-FIN-003, UC-FIN-004, UC-FIN-005, UC-FIN-006, UC-FIN-010): each narrows the journal lines the figures are read from, all together. It only reports a change; the page
 * keeps the filters in its URL and gives them back. The values come from the dimensions' list, which needs `dimension.read`: a person
 * without it gets no bar, and a filter in the link still applies.
 */
@Component({
  selector: 'bba-dimension-filter',
  imports: [SelectComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (available()) {
      <bba-select
        class="dimension"
        data-testid="filter-region"
        [label]="'reporting.dimensionFilter.region' | translate"
        [emptyLabel]="'reporting.dimensionFilter.all' | translate"
        [control]="region"
        [options]="options().regions"
      />
      <bba-select
        class="dimension"
        data-testid="filter-branch"
        [label]="'reporting.dimensionFilter.branch' | translate"
        [emptyLabel]="'reporting.dimensionFilter.all' | translate"
        [control]="branch"
        [options]="options().branches"
      />
      <bba-select
        class="dimension"
        data-testid="filter-cost-center"
        [label]="'reporting.dimensionFilter.costCenter' | translate"
        [emptyLabel]="'reporting.dimensionFilter.all' | translate"
        [control]="costCenter"
        [options]="options()['cost-centers']"
      />
      <bba-select
        class="dimension"
        data-testid="filter-business-line"
        [label]="'reporting.dimensionFilter.businessLine' | translate"
        [emptyLabel]="'reporting.dimensionFilter.all' | translate"
        [control]="businessLine"
        [options]="options()['business-lines']"
      />
    }
  `,
  styles: `
    :host {
      display: contents;
    }
    .dimension {
      flex: 0 0 14rem;
    }
  `
})
export class DimensionFilterComponent implements OnInit {
  readonly value = input.required<DimensionParams>();
  readonly changed = output<DimensionParams>();

  private readonly api = inject(DimApi);
  private readonly destroy = inject(DestroyRef);
  protected readonly available = signal(false);
  protected readonly options = signal<Readonly<Record<Kind, readonly SelectOption[]>>>({
    regions: [],
    branches: [],
    'cost-centers': [],
    'business-lines': []
  });

  protected readonly region = new FormControl<string | null>(null);
  protected readonly branch = new FormControl<string | null>(null);
  protected readonly costCenter = new FormControl<string | null>(null);
  protected readonly businessLine = new FormControl<string | null>(null);

  constructor() {
    const session = inject(SessionStore);
    effect(() => {
      const value = this.value();
      this.region.setValue(value.region, { emitEvent: false });
      this.branch.setValue(value.sucursal, { emitEvent: false });
      this.costCenter.setValue(value.centro, { emitEvent: false });
      this.businessLine.setValue(value.linea, { emitEvent: false });
    });
    this.available.set(session.can('dimension.read'));
  }

  ngOnInit(): void {
    for (const control of [this.region, this.branch, this.costCenter, this.businessLine]) {
      control.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() =>
        this.changed.emit({
          region: this.region.value,
          sucursal: this.branch.value,
          centro: this.costCenter.value,
          linea: this.businessLine.value
        })
      );
    }
    if (this.available()) void this.load();
  }

  /** Every value of each kind, inactive ones too (a value with lines may be inactive now); a failure only leaves a list empty. */
  private async load(): Promise<void> {
    const [regions, branches, costCenters, businessLines] = await Promise.all(KINDS.map(({ kind }) => this.values(kind)));
    this.options.set({ regions, branches, 'cost-centers': costCenters, 'business-lines': businessLines });
    // The values of the URL show in the boxes once their options are known.
    const value = this.value();
    this.region.setValue(value.region, { emitEvent: false });
    this.branch.setValue(value.sucursal, { emitEvent: false });
    this.costCenter.setValue(value.centro, { emitEvent: false });
    this.businessLine.setValue(value.linea, { emitEvent: false });
  }

  private async values(kind: Kind): Promise<SelectOption[]> {
    try {
      const options: SelectOption[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(this.api.listDimensionValues({ path: { kind }, query: { page, size: PAGE_SIZE } }));
        options.push(...answer.items.map((item) => ({ value: item.id, label: `${item.code} · ${item.name}` })));
        if (!answer.page.hasNext) return options;
      }
    } catch {
      return [];
    }
  }
}
