import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { MAT_DIALOG_DATA, MatDialogActions, MatDialogContent, MatDialogRef, MatDialogTitle } from '@angular/material/dialog';
import { MatIcon } from '@angular/material/icon';
import type { DteRowResponse } from '@bba/api';
import { IntApi } from '@bba/api/int';
import { InvApi } from '@bba/api/inv';
import { type ApiError, IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  ConfirmDialogService,
  SpinnerComponent,
  formatCount,
  formatMoney
} from '@bba/ui';
import { branchOptions, loadBranches } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { type BulkSummary, bulkChunks, bulkPick, bulkReasonParams, bulkSummary, ifMatch } from '../dte-rules';

export interface BulkDialogData {
  readonly batchId: string;
  readonly version: number;
  /** The rows the user picked on the batch's page; empty: every ready row (UC-INT-005 step 1, the user's decision 2026-11-28). */
  readonly selected: readonly string[];
}

/** What the dialog did: how many invoices it recorded, and whether a refusal stopped it. */
export interface BulkDialogResult {
  readonly recorded: number;
  readonly stopped: boolean;
}

const PAGE = 200;

/**
 * "Registrar listas" (UC-INT-005): the branch (Sucursal, required) and the rows ready for bulk now, read whole (every page of
 * `bulkReady=true`): the ones the user picked on the batch's page that are still ready, or every ready row when none was picked (the
 * dialog says which, and how many picked rows are no longer ready), with their supplier, account, cost centre, base, IVA and total,
 * the sums by supplier and the grand sums (base and IVA "—" for a reader who cannot see the expense). "Registrar" asks first (each DTE
 * becomes a posted invoice), then sends the rows in requests of 50 in row order, each with the key of its rows and the batch's version the
 * previous answer gave (A1). A refusal stops the requests: the reason is said (the row and why, E4 and E5), the ready rows are read
 * again, a row purchasing refused is left out, and "Registrar" offers the rest. Closes with how many were recorded.
 */
@Component({
  selector: 'bba-dte-bulk-dialog',
  imports: [
    MatDialogTitle,
    MatDialogContent,
    MatDialogActions,
    MatIcon,
    ReactiveFormsModule,
    BannerComponent,
    ButtonComponent,
    ComboboxComponent,
    SpinnerComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <h2 mat-dialog-title>{{ 'integrations.bulk.title' | translate }}</h2>
    <form [formGroup]="form" (ngSubmit)="save()" novalidate>
      <mat-dialog-content>
        <div class="form-stack">
          <p class="note">{{ 'integrations.bulk.intro' | translate }}</p>
          @if (!loading() && !loadError() && rows().length > 0) {
            <p class="note" data-testid="bulk-scope">
              {{ (pick().picked ? 'integrations.bulk.scopePicked' : 'integrations.bulk.scopeAll') | translate: { count: rows().length } }}
            </p>
            @if (dropped() > 0) {
              <p class="text-secondary note" data-testid="bulk-dropped">
                {{ 'integrations.bulk.dropped' | translate: { count: dropped() } }}
              </p>
            }
          }
          <bba-combobox
            data-testid="bulk-branch"
            [label]="'integrations.bulk.branch' | translate"
            [control]="branch"
            [options]="branches()"
          />
          @if (loading()) {
            <bba-spinner [label]="'integrations.bulk.loading' | translate" />
          } @else if (loadError(); as error) {
            <bba-banner tone="danger">{{ errorText(error) }}</bba-banner>
            <div>
              <bba-button variant="text" icon="refresh" [label]="'integrations.common.retry' | translate" (clicked)="loadRows()" />
            </div>
          } @else if (rows().length === 0) {
            <bba-banner tone="info" data-testid="bulk-none">{{
              (pick().picked && recorded() === 0 ? 'integrations.bulk.nonePicked' : 'integrations.bulk.none') | translate
            }}</bba-banner>
          } @else {
            <dl class="sums" data-testid="bulk-sums">
              <div>
                <dt>{{ 'integrations.bulk.count' | translate }}</dt>
                <dd data-testid="bulk-count">{{ count(summary().count) }}</dd>
              </div>
              <div>
                <dt>{{ 'integrations.bulk.base' | translate }}</dt>
                <dd data-testid="bulk-base">{{ amount(summary().base) }}</dd>
              </div>
              <div>
                <dt>{{ 'integrations.bulk.vat' | translate }}</dt>
                <dd data-testid="bulk-vat">{{ amount(summary().vat) }}</dd>
              </div>
              <div>
                <dt>{{ 'integrations.bulk.total' | translate }}</dt>
                <dd data-testid="bulk-total">Q {{ money(summary().total) }}</dd>
              </div>
            </dl>
            <div class="table-wrap suppliers-wrap">
              <table class="data-table" data-testid="bulk-suppliers">
                <caption class="sr-only">
                  {{
                    'integrations.bulk.bySupplier' | translate
                  }}
                </caption>
                <thead>
                  <tr>
                    <th scope="col">{{ 'integrations.row.supplier' | translate }}</th>
                    <th scope="col" class="num">{{ 'integrations.bulk.count' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'integrations.bulk.base' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'integrations.bulk.vat' | translate }}</th>
                    <th scope="col" class="num">{{ 'integrations.bulk.total' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (supplier of summary().suppliers; track supplier.nit) {
                    <tr data-testid="bulk-supplier" [attr.data-nit]="supplier.nit">
                      <th scope="row">
                        <span class="block">{{ supplier.name }}</span>
                        <span class="caption text-secondary mono">{{ supplier.nit }}</span>
                      </th>
                      <td class="num" data-testid="bulk-supplier-count">{{ count(supplier.count) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ figure(supplier.base) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ figure(supplier.vat) }}</td>
                      <td class="num cell-nowrap" data-testid="bulk-supplier-total">{{ money(supplier.total) }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <div class="table-wrap">
              <table class="data-table" data-testid="bulk-rows">
                <caption class="sr-only">
                  {{
                    'integrations.bulk.rows' | translate
                  }}
                </caption>
                <thead>
                  <tr>
                    <th scope="col">{{ 'integrations.row.dte' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'integrations.row.supplier' | translate }}</th>
                    <th scope="col" class="hide-xs">{{ 'integrations.bulk.account' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'integrations.bulk.base' | translate }}</th>
                    <th scope="col" class="num hide-xs">{{ 'integrations.bulk.vat' | translate }}</th>
                    <th scope="col" class="num">{{ 'integrations.bulk.total' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of rows(); track row.id) {
                    <tr data-testid="bulk-row" [attr.data-position]="row.position">
                      <td>
                        <span class="mono cell-nowrap">{{ row.series }}-{{ row.number }}</span>
                        <span class="caption text-secondary supplier-inline">{{ row.supplier?.legalName ?? row.issuer.name }}</span>
                      </td>
                      <td class="hide-xs">{{ row.supplier?.legalName ?? row.issuer.name }}</td>
                      <td class="hide-xs">
                        @if (row.expense; as expense) {
                          <span class="mono">{{ expense.account.code }}</span> {{ expense.account.name }}
                          @if (expense.costCenter; as center) {
                            <span class="caption text-secondary">{{
                              'integrations.bulk.costCenter' | translate: { name: center.name }
                            }}</span>
                          }
                        }
                      </td>
                      <td class="num cell-nowrap hide-xs">{{ figure(row.expense?.base) }}</td>
                      <td class="num cell-nowrap hide-xs">{{ figure(row.expense?.vat) }}</td>
                      <td class="num cell-nowrap">{{ money(row.total) }}</td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
            <p class="text-secondary text-caption note">{{ 'integrations.bulk.note' | translate }}</p>
          }
          @if (recorded() > 0) {
            <bba-banner tone="success" data-testid="bulk-recorded">{{
              'integrations.bulk.recordedSoFar' | translate: { count: recorded() }
            }}</bba-banner>
          }
          @if (excluded().size > 0) {
            <p class="text-secondary note" data-testid="bulk-excluded">
              {{ 'integrations.bulk.excluded' | translate: { count: excluded().size } }}
            </p>
          }
        </div>
        @if (failure(); as failed) {
          <div class="form-error" role="alert" data-testid="bulk-failure">
            <mat-icon aria-hidden="true">error</mat-icon>
            <span>{{ failed }}</span>
          </div>
        }
      </mat-dialog-content>
      <mat-dialog-actions align="end">
        <bba-button variant="text" [label]="'integrations.common.close' | translate" [disabled]="saving()" (clicked)="close()" />
        <bba-button
          type="submit"
          variant="filled"
          icon="task_alt"
          data-testid="bulk-save"
          [label]="'integrations.bulk.save' | translate: { count: rows().length }"
          [loading]="saving()"
          [disabled]="saving() || loading() || rows().length === 0"
        />
      </mat-dialog-actions>
    </form>
  `,
  styles: `
    @use 'breakpoints' as bp;
    form {
      display: contents;
    }
    .note {
      margin: 0;
    }
    .sums {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2) var(--space-5);
      margin: 0;
    }
    .sums dt {
      color: var(--text-secondary);
    }
    .sums dd {
      margin: 0;
      font-weight: var(--font-weight-semibold);
      font-variant-numeric: tabular-nums;
    }
    .caption {
      display: block;
      font-size: var(--font-size-caption);
    }
    .supplier-inline {
      display: none;
      @include bp.down(xs) {
        display: block;
      }
    }
    .block {
      display: block;
    }
    .table-wrap {
      max-height: 40vh;
      overflow: auto;
    }
    .suppliers-wrap {
      max-height: 25vh;
    }
    .form-error {
      margin-top: var(--space-4);
    }
  `
})
export class BulkDialog implements OnInit {
  private readonly data = inject<BulkDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject<MatDialogRef<BulkDialog, BulkDialogResult>>(MatDialogRef);
  private readonly api = inject(IntApi);
  private readonly inventory = inject(InvApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly translate = inject(TranslateService);

  protected readonly branch = new FormControl<string | null>(null, Validators.required);
  protected readonly form = new FormGroup({ branch: this.branch });
  protected readonly branches = signal<ComboOption[]>([]);
  private readonly ready = signal<DteRowResponse[]>([]);
  /** Rows purchasing refused (E5), left out of the next "Registrar". */
  protected readonly excluded = signal<ReadonlySet<string>>(new Set());
  private readonly selected: ReadonlySet<string> = new Set(this.data.selected);
  /** The rows recorded by an earlier request of this dialog: no longer ready, and not "dropped" either. */
  private readonly recordedIds = signal<ReadonlySet<string>>(new Set());
  /** The picked rows still ready, or every ready row (UC-INT-005 step 1). */
  protected readonly pick = computed(() => bulkPick(this.ready(), this.selected));
  protected readonly rows = computed(() => this.pick().rows.filter((row) => !this.excluded().has(row.id)));
  /** Picked rows that are not ready now and were neither recorded here nor refused (recorded, discarded or changed elsewhere). */
  protected readonly dropped = computed(() => {
    const ready = new Set(this.ready().map((row) => row.id));
    return [...this.selected].filter((id) => !ready.has(id) && !this.recordedIds().has(id) && !this.excluded().has(id)).length;
  });
  protected readonly summary = computed<BulkSummary>(() => bulkSummary(this.rows()));
  protected readonly loading = signal(true);
  protected readonly loadError = signal<ApiError | null>(null);
  protected readonly saving = signal(false);
  protected readonly recorded = signal(0);
  protected readonly failure = signal<string | null>(null);
  private version = this.data.version;
  private stopped = false;
  /** One key per chunk of rows, kept across a retry of the same rows; other rows are another request. */
  private readonly keys = new Map<string, IdempotencyKey>();

  ngOnInit(): void {
    void this.loadBranches();
    void this.loadRows();
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  /** A base or an IVA the reader may not see (null: no `supplier.read`, UseCase-INT.md "Visibility"). */
  protected figure(cents: number | null | undefined): string {
    return cents === null || cents === undefined ? '—' : formatMoney(cents);
  }

  protected amount(cents: number | null): string {
    return cents === null ? '—' : `Q ${formatMoney(cents)}`;
  }

  protected errorText(error: ApiError): string {
    return this.translate.instant(errorKey(error.code), error.params) as string;
  }

  private async loadBranches(): Promise<void> {
    try {
      const options = branchOptions((await loadBranches(this.inventory)).filter((branch) => branch.active));
      this.branches.set(options);
      if (options.length === 1) this.branch.setValue(options[0].value);
    } catch {
      this.branches.set([]);
    }
  }

  /** Every row ready for bulk now, whatever the page (`bulkReady=true`, the batch's version with it). */
  protected async loadRows(): Promise<void> {
    this.loading.set(true);
    this.loadError.set(null);
    try {
      const rows: DteRowResponse[] = [];
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(
          this.api.getDteBatch({ path: { id: this.data.batchId }, query: { bulkReady: true, sort: 'position', page, size: PAGE } })
        );
        this.version = answer.version;
        rows.push(...(answer.rows?.items ?? []));
        if (!answer.rows?.page.hasNext) break;
      }
      this.ready.set(rows);
    } catch (error) {
      this.loadError.set(toApiError(error));
    } finally {
      this.loading.set(false);
    }
  }

  protected close(): void {
    if (!this.saving()) this.dialogRef.close({ recorded: this.recorded(), stopped: this.stopped });
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.branch.markAsTouched();
    const rows = this.rows();
    if (this.branch.invalid || rows.length === 0) return;
    this.saving.set(true);
    this.failure.set(null);
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'integrations.bulk.confirm.title',
        message: 'integrations.bulk.confirm.message',
        warning: 'integrations.bulk.confirm.warning',
        params: { count: rows.length, total: formatMoney(this.summary().total) },
        confirmLabel: 'integrations.bulk.confirm.confirm',
        icon: 'task_alt'
      })
    );
    if (!confirmed) {
      this.saving.set(false);
      return;
    }
    this.dialogRef.disableClose = true;
    try {
      for (const ids of bulkChunks(rows)) {
        const chunk = ids.join(',');
        const key = this.keys.get(chunk) ?? new IdempotencyKey();
        this.keys.set(chunk, key);
        const answer = await firstValueFrom(
          this.api.recordDteRows(
            { path: { id: this.data.batchId }, header: { 'If-Match': ifMatch(this.version), 'Idempotency-Key': key.current() } },
            { branchId: this.branch.value!, rowIds: ids }
          )
        );
        this.keys.delete(chunk);
        this.version = answer.version;
        this.recorded.update((count) => count + (answer.recorded?.length ?? ids.length));
        this.recordedIds.update((set) => new Set([...set, ...ids]));
      }
      this.dialogRef.disableClose = false;
      this.dialogRef.close({ recorded: this.recorded(), stopped: false });
    } catch (error) {
      this.stopped = true;
      await this.refused(toApiError(error));
      this.dialogRef.disableClose = false;
      // Only after a refusal: a dialog that closes on success stays locked while it fades out.
      this.saving.set(false);
    }
  }

  /** E4, E5, E6: the row and why, in words; the ready rows read again; a row purchasing refused is left out of the next try. */
  private async refused(error: ApiError): Promise<void> {
    const params = error.params as Record<string, unknown>;
    switch (error.code) {
      case 'INT_ROW_NOT_READY':
        this.failure.set(this.t('bulk.notReady', { row: params['row'], status: this.t(`status.${String(params['status'])}`) }) as string);
        break;
      case 'INT_BULK_ROW_REFUSED': {
        const reason = String(params['reason'] ?? '');
        const reasonParams = bulkReasonParams(params['reasonParams']);
        const text =
          reason === 'VALIDATION_FAILED'
            ? this.t('bulk.fieldRefused', {
                field: reasonParams['field'],
                error: this.translate.instant(fieldErrorKey(String(reasonParams['code'] ?? '')))
              })
            : reason === 'PAY_ADVANCE_CONFIRMATION_REQUIRED'
              ? // Slice 14c-1 (UC-INT-005): a supplier with an open advance is recorded one by one, where the invoice says what it does with it.
                this.t('bulk.advanceOpen', { advances: reasonParams['advances'] })
              : reason === 'PAY_DUPLICATE_AUTHORIZATION' && typeof reasonParams['invoice'] === 'string'
                ? this.t('bulk.duplicateAuthorization', { invoice: reasonParams['invoice'] })
                : (this.translate.instant(errorKey(reason), reasonParams) as string);
        this.failure.set(this.t('bulk.refused', { row: params['row'], reason: text }));
        const rowId = params['rowId'];
        if (typeof rowId === 'string') this.excluded.update((set) => new Set([...set, rowId]));
        break;
      }
      case 'VERSION_CONFLICT':
        this.failure.set(this.t('bulk.conflict'));
        break;
      default:
        this.failure.set(this.translate.instant(errorKey(error.code), params) as string);
    }
    await this.loadRows();
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`integrations.${key}`, params) as string;
  }
}
