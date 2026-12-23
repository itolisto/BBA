import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, input, output, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { type AbstractControl, FormControl, type ValidationErrors } from '@angular/forms';
import type { AdvanceBankOption, AdvanceLineResponse, AdvanceRulesRequest, PayrollRunResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { SessionStore, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  FieldComponent,
  KeyValueComponent,
  type KeyValueItem,
  MoneyInputComponent,
  type SelectOption,
  SelectComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, merge } from 'rxjs';
import { employeesText } from '../changes/changes-rules';
import {
  ADVANCE_MODES,
  ADVANCE_NOTE_LIMITS,
  type AdvanceMode,
  DEFAULT_RATE_BP,
  type CutRuleDraft,
  advanceAmount,
  advanceMarks,
  bpToPercent,
  canEditCut,
  cutBankLabel,
  cutBanksFor,
  cutDefaultAccount,
  cutRules,
  percentToBp,
  ruleFits,
  sealState
} from './runs-rules';

/** One file's row while the cut is edited: its server line and the controls of the rule. */
interface CutRow {
  readonly line: AdvanceLineResponse;
  readonly mode: FormControl<string | null>;
  readonly rate: FormControl<string>;
  readonly amount: FormControl<number | null>;
  readonly note: FormControl<string>;
}

const invalid = (key: string): ValidationErrors => ({ server: { key, params: {} } });

/**
 * The cut of an advance run (UC-PRL-081, UC-PRL-082; T-PRL-RUN RUN-2, V338:Q13): the general rate, what each file takes (the general rate,
 * its own rate, a fixed amount or none with a note), the amount it comes to against what the file has earned to the 15th and to the
 * month's end, the asset account the advance debits, the bank it is paid from, the three confirmations and the load's seal. The run's
 * preparer edits it while the run is a draft (the API refuses anyone else); otherwise it is read-only. "Guardar anticipo" replaces the whole
 * cut and clears the seal (`PUT .../advance-rules`); "Confirmar carga" seals what the server holds, so it waits for the saved cut.
 */
@Component({
  selector: 'bba-advance-cut-panel',
  imports: [
    BannerComponent,
    ButtonComponent,
    CardComponent,
    CheckboxComponent,
    FieldComponent,
    KeyValueComponent,
    MoneyInputComponent,
    SelectComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (advance(); as cut) {
      <bba-card [heading]="'payroll.runs.cut.title' | translate">
        <div class="stack" data-testid="advance-cut">
          @if (cut.revisions > 0) {
            <p class="text-secondary" data-testid="cut-revisions">
              {{ 'payroll.runs.cut.revisions' | translate: { count: cut.revisions } }}
            </p>
          }

          @if (editing()) {
            <p class="text-secondary">{{ 'payroll.runs.cut.intro' | translate }}</p>
            <div class="form-grid">
              <bba-field
                data-testid="cut-general-rate"
                name="generalRate"
                inputMode="decimal"
                [label]="'payroll.runs.cut.generalRate' | translate"
                [hint]="'payroll.runs.cut.generalRateHint' | translate"
                [control]="general"
                [maxLength]="6"
              />
              <bba-select
                data-testid="cut-account"
                [label]="'payroll.runs.cut.account' | translate"
                [hint]="'payroll.runs.cut.accountHint' | translate"
                [control]="account"
                [options]="accountOptions()"
              />
              <bba-select
                data-testid="cut-bank"
                [label]="'payroll.runs.cut.bank' | translate"
                [hint]="'payroll.runs.cut.bankHint' | translate"
                [control]="bank"
                [options]="bankOptions()"
              />
            </div>
          } @else {
            <bba-key-value data-testid="cut-summary" [items]="summary()" />
          }

          <bba-table data-testid="cut-lines" [label]="'payroll.runs.cut.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.fields.employeeCode' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.runs.cut.salary' | translate }}</th>
                <th scope="col">{{ 'payroll.runs.cut.mode' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.runs.cut.amount' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.runs.cut.earned' | translate }}</th>
                <th scope="col" class="num hide-sm">{{ 'payroll.runs.cut.ceiling' | translate }}</th>
                <th scope="col">{{ 'payroll.runs.cut.marks' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (item of view(); track item.line.employeeId) {
                <tr data-testid="cut-row" [attr.data-code]="item.line.employeeCode" [attr.data-mode]="item.mode">
                  <th scope="row">
                    <span class="mono code">{{ item.line.employeeCode }}</span>
                    <span class="text-secondary name">{{ item.line.name }}</span>
                  </th>
                  <td class="num hide-sm">{{ money(item.line.salary) }}</td>
                  <td>
                    @if (editing() && item.row) {
                      <bba-select
                        data-testid="cut-mode"
                        [label]="'payroll.runs.cut.mode' | translate"
                        [control]="item.row.mode"
                        [options]="modeOptions"
                      />
                      @switch (item.mode) {
                        @case ('PORCENTAJE') {
                          <bba-field
                            data-testid="cut-rate"
                            inputMode="decimal"
                            [name]="'rate-' + item.line.employeeCode"
                            [label]="'payroll.runs.cut.rate' | translate"
                            [control]="item.row.rate"
                            [maxLength]="6"
                          />
                        }
                        @case ('MONTO') {
                          <bba-money-input
                            data-testid="cut-amount-input"
                            [name]="'amount-' + item.line.employeeCode"
                            [label]="'payroll.runs.cut.fixedAmount' | translate"
                            [control]="item.row.amount"
                          />
                        }
                        @case ('OMITIR') {
                          <bba-field
                            data-testid="cut-note"
                            [name]="'note-' + item.line.employeeCode"
                            [label]="'payroll.runs.cut.note' | translate"
                            [control]="item.row.note"
                            [maxLength]="noteLimits.max"
                          />
                        }
                      }
                    } @else {
                      <span data-testid="cut-mode-text">{{ 'payroll.runs.cut.modes.' + item.mode | translate }}</span>
                      @switch (item.mode) {
                        @case ('PORCENTAJE') {
                          <span class="text-secondary"> · {{ percentText(item.line.rateBp) }}</span>
                        }
                        @case ('MONTO') {
                          <span class="text-secondary"> · {{ money(item.line.amountSet ?? 0) }}</span>
                        }
                        @case ('OMITIR') {
                          <span class="text-secondary name">{{ item.line.note }}</span>
                        }
                      }
                    }
                  </td>
                  <td class="num" data-testid="cut-amount">{{ money(item.amount) }}</td>
                  <td class="num hide-sm" data-testid="cut-earned">{{ money(item.line.earnedTo15) }}</td>
                  <td class="num hide-sm" data-testid="cut-ceiling">{{ money(item.line.ceiling) }}</td>
                  <td class="cell-nowrap">
                    @if (item.marks.excess) {
                      <bba-status-tag data-testid="cut-excess" tone="warning" [label]="'payroll.runs.cut.excess' | translate" />
                    }
                    @if (item.marks.overCeiling) {
                      <bba-status-tag data-testid="cut-over-ceiling" tone="danger" [label]="'payroll.runs.cut.overCeiling' | translate" />
                    }
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>

          @if (editing()) {
            <div class="checks">
              <bba-checkbox
                data-testid="cut-excess-confirm"
                [label]="'payroll.runs.cut.confirmExcess' | translate"
                [checked]="excessConfirmed()"
                (checkedChange)="excessConfirmed.set($event)"
              />
              <bba-checkbox
                data-testid="cut-zero-confirm"
                [label]="'payroll.runs.cut.confirmZero' | translate"
                [checked]="zeroConfirmed()"
                (checkedChange)="zeroConfirmed.set($event)"
              />
              <bba-checkbox
                data-testid="cut-month-confirm"
                [label]="'payroll.runs.cut.confirmMonth' | translate"
                [checked]="monthConfirmed()"
                (checkedChange)="monthConfirmed.set($event)"
              />
            </div>
          }

          @if (failure(); as failure) {
            <bba-banner tone="danger" data-testid="cut-error">{{ failure.key | translate: failure.params }}</bba-banner>
          }

          <div class="seal" data-testid="cut-seal" [attr.data-state]="seal()">
            <bba-status-tag [tone]="sealTone()" [label]="'payroll.runs.cut.seal.' + seal() | translate" />
            @if (cut.loadConfirmedAt) {
              <span class="text-secondary">{{
                'payroll.runs.cut.seal.by' | translate: { name: cut.loadConfirmedByName ?? '—', at: instant(cut.loadConfirmedAt) }
              }}</span>
            }
          </div>

          @if (editing()) {
            <div class="actions">
              <bba-button
                variant="outlined"
                icon="check"
                data-testid="cut-save"
                [loading]="saving()"
                [disabled]="sealing()"
                [label]="'payroll.runs.cut.save' | translate"
                (clicked)="save()"
              />
              <bba-button
                variant="outlined"
                icon="verified"
                data-testid="cut-confirm-load"
                [loading]="sealing()"
                [disabled]="dirty() || saving()"
                [label]="'payroll.runs.cut.confirmLoad' | translate"
                (clicked)="confirmLoad()"
              />
            </div>
            @if (dirty()) {
              <p class="text-secondary" data-testid="cut-dirty">{{ 'payroll.runs.cut.dirty' | translate }}</p>
            }
          }
        </div>
      </bba-card>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    .stack {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .form-grid {
      display: grid;
      grid-template-columns: repeat(auto-fit, minmax(16rem, 1fr));
      gap: var(--space-4);
    }
    .checks,
    .actions,
    .seal {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .code {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
    .name {
      display: block;
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class AdvanceCutPanel {
  readonly run = input.required<PayrollRunResponse>();
  /** The page's read of the run, after a save or a seal, and when it moved under the preparer: the buttons wait for it. */
  readonly reloadRun = input.required<() => Promise<unknown>>();
  /** The form differs from what the server holds: the page keeps "Enviar" shut until it is saved. */
  readonly dirtyChange = output<boolean>();

  private readonly api = inject(PrlApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly session = inject(SessionStore);

  protected readonly advance = computed(() => this.run().advance ?? null);
  protected readonly noteLimits = ADVANCE_NOTE_LIMITS;
  protected readonly modeOptions: SelectOption[] = ADVANCE_MODES.map((mode) => ({
    value: mode,
    label: this.translate.instant(`payroll.runs.cut.modes.${mode}`)
  }));

  protected readonly editing = computed(() => canEditCut(this.run(), this.session.me()?.user?.id, this.session.can('payroll.prepare')));

  protected readonly general = new FormControl<string>('', {
    nonNullable: true,
    validators: [
      (control: AbstractControl<string>) => (percentToBp(control.value) === null ? invalid('payroll.runs.cut.rateInvalid') : null)
    ]
  });
  protected readonly account = new FormControl<string | null>(null);
  protected readonly bank = new FormControl<string | null>(null);
  protected readonly excessConfirmed = signal(false);
  protected readonly zeroConfirmed = signal(false);
  protected readonly monthConfirmed = signal(false);
  private readonly accounts = signal<SelectOption[]>([]);
  private readonly banks = signal<AdvanceBankOption[]>([]);
  protected readonly accountOptions = computed<SelectOption[]>(() => {
    const options = [...this.accounts()];
    const cut = this.advance();
    if (cut?.advanceAccountId && !options.some((option) => option.value === cut.advanceAccountId)) {
      options.unshift({ value: cut.advanceAccountId, label: `${cut.advanceAccountCode ?? ''} ${cut.advanceAccountName ?? ''}`.trim() });
    }
    return options;
  });
  /** The banks of the lookup that do not book on the chosen account; a saved bank the lookup does not list shows by its name. */
  protected readonly bankOptions = computed<SelectOption[]>(() => {
    this.tick();
    const options = cutBanksFor(this.banks(), this.account.value).map((bank) => ({ value: bank.id, label: cutBankLabel(bank) }));
    const saved = this.run().bankAccountId;
    const name = this.advance()?.bankAccountName;
    if (saved && name && !this.banks().some((bank) => bank.id === saved)) {
      options.unshift({ value: saved, label: name });
    }
    return options;
  });
  private readonly rows = signal<CutRow[]>([]);
  /** Bumped by every change of a control, so the amounts and marks read the controls again. */
  private readonly tick = signal(0);
  protected readonly saving = signal(false);
  protected readonly sealing = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private choicesLoading = false;

  /** Each file with the amount its rule gives and its marks: from the controls while the cut is edited, from the server otherwise. */
  protected readonly view = computed(() => {
    this.tick();
    const cut = this.advance();
    if (!cut) return [];
    const editing = this.editing();
    const generalBp = editing ? (percentToBp(this.general.value) ?? 0) : cut.generalRateBp;
    const byId = new Map(this.rows().map((row) => [row.line.employeeId, row]));
    return cut.employees.map((line) => {
      const row = editing ? byId.get(line.employeeId) : undefined;
      const mode = (row ? row.mode.value : line.mode) as AdvanceMode;
      const amount = row ? advanceAmount(line.salary, mode, generalBp, percentToBp(row.rate.value), row.amount.value) : line.amount;
      return { line, row, mode, amount, marks: advanceMarks(amount, line.earnedTo15, line.ceiling) };
    });
  });

  /** The cut as the form says it (what "Guardar anticipo" sends). */
  private readonly body = computed<AdvanceRulesRequest>(() => {
    this.tick();
    const drafts: CutRuleDraft[] = this.rows().map((row) => this.draftOf(row));
    return {
      generalRateBp: percentToBp(this.general.value) ?? -1,
      rules: cutRules(drafts),
      advanceAccountId: this.account.getRawValue(),
      bankAccountId: this.bank.getRawValue(),
      excessConfirmed: this.excessConfirmed(),
      zeroConfirmed: this.zeroConfirmed(),
      monthConfirmed: this.monthConfirmed()
    };
  });

  /** The cut as the server holds it, in the shape of the body. */
  private readonly stored = computed<AdvanceRulesRequest | null>(() => {
    const cut = this.advance();
    if (!cut) return null;
    return {
      generalRateBp: cut.generalRateBp,
      rules: cutRules(
        cut.employees.map((line) => ({
          employeeId: line.employeeId,
          mode: line.mode,
          rateBp: line.rateBp ?? null,
          amount: line.amountSet ?? null,
          note: line.note ?? ''
        }))
      ),
      advanceAccountId: cut.advanceAccountId ?? null,
      bankAccountId: this.run().bankAccountId ?? null,
      excessConfirmed: cut.excessConfirmed,
      zeroConfirmed: cut.zeroConfirmed,
      monthConfirmed: cut.monthConfirmed
    };
  });

  protected readonly dirty = computed(() => this.editing() && JSON.stringify(this.body()) !== JSON.stringify(this.stored()));

  protected readonly seal = computed(() => {
    const cut = this.advance();
    return cut ? sealState(cut, this.session.me()?.user?.id) : 'NONE';
  });

  protected readonly sealTone = computed(() => {
    switch (this.seal()) {
      case 'MINE':
        return 'success' as const;
      case 'NONE':
        return 'neutral' as const;
      default:
        return 'warning' as const;
    }
  });

  /** The read-only view of the cut: the rate, the account, the bank and the confirmations. */
  protected readonly summary = computed<KeyValueItem[]>(() => {
    const cut = this.advance();
    if (!cut) return [];
    const yes = (value: boolean) => this.translate.instant(value ? 'payroll.runs.cut.yes' : 'payroll.runs.cut.no');
    const bankName = cut.bankAccountName;
    return [
      { label: this.translate.instant('payroll.runs.cut.generalRate'), value: `${bpToPercent(cut.generalRateBp)} %` },
      {
        label: this.translate.instant('payroll.runs.cut.account'),
        value: cut.advanceAccountCode ? `${cut.advanceAccountCode} ${cut.advanceAccountName ?? ''}`.trim() : '—',
        mono: true
      },
      {
        label: this.translate.instant('payroll.runs.cut.bank'),
        value: bankName ?? (cut.bankAccountId || this.run().bankAccountId ? this.translate.instant('payroll.runs.cut.bankChosen') : '—')
      },
      { label: this.translate.instant('payroll.runs.cut.confirmExcess'), value: yes(cut.excessConfirmed) },
      { label: this.translate.instant('payroll.runs.cut.confirmZero'), value: yes(cut.zeroConfirmed) },
      { label: this.translate.instant('payroll.runs.cut.confirmMonth'), value: yes(cut.monthConfirmed) }
    ];
  });

  constructor() {
    // The form is rebuilt from the server's cut whenever the run changes (its version moves with every write).
    effect(() => {
      const run = this.run();
      untracked(() => this.rebuild(run));
    });
    effect(() => this.dirtyChange.emit(this.dirty()));
    this.account.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => this.dropBankOfAccount());
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected instant(iso: string | null | undefined): string {
    return iso ? formatInstant(iso) : '—';
  }

  protected percentText(bp: number | null | undefined): string {
    return `${bpToPercent(bp ?? 0)} %`;
  }

  /** Builds the controls from the run's cut: the general rate, each file's rule, the account, the bank and the confirmations. */
  private rebuild(run: PayrollRunResponse): void {
    const cut = run.advance;
    if (!cut) return;
    // The pickers' lists are read once, when the preparer first edits the cut (a reader reads the names the cut carries).
    if (!this.choicesLoading && this.editing()) {
      this.choicesLoading = true;
      queueMicrotask(() => void this.loadChoices());
    }
    this.general.setValue(bpToPercent(cut.generalRateBp ?? DEFAULT_RATE_BP), { emitEvent: false });
    this.account.setValue(cut.advanceAccountId ?? null, { emitEvent: false });
    this.bank.setValue(run.bankAccountId ?? null, { emitEvent: false });
    this.excessConfirmed.set(cut.excessConfirmed);
    this.zeroConfirmed.set(cut.zeroConfirmed);
    this.monthConfirmed.set(cut.monthConfirmed);
    const rows = cut.employees.map((line) => this.rowOf(line));
    this.rows.set(rows);
    this.failure.set(null);
    const controls: AbstractControl[] = [this.general, this.account, this.bank];
    for (const row of rows) controls.push(row.mode, row.rate, row.amount, row.note);
    merge(...controls.map((control) => control.valueChanges))
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => this.tick.update((n) => n + 1));
    this.tick.update((n) => n + 1);
  }

  private rowOf(line: AdvanceLineResponse): CutRow {
    const mode = new FormControl<string | null>(line.mode);
    const modeOf = () => mode.value as AdvanceMode;
    const rate = new FormControl(line.rateBp === null || line.rateBp === undefined ? '' : bpToPercent(line.rateBp), {
      nonNullable: true,
      validators: [
        (c: AbstractControl<string>) =>
          modeOf() === 'PORCENTAJE' && percentToBp(c.value) === null ? invalid('payroll.runs.cut.rateInvalid') : null
      ]
    });
    const amount = new FormControl<number | null>(line.amountSet ?? null, {
      validators: [
        (c: AbstractControl<number | null>) =>
          modeOf() === 'MONTO' && (c.value ?? 0) < 1 ? invalid('payroll.runs.cut.amountInvalid') : null
      ]
    });
    const note = new FormControl(line.note ?? '', {
      nonNullable: true,
      validators: [
        (c: AbstractControl<string>) => {
          const length = c.value.trim().length;
          return modeOf() === 'OMITIR' && (length < ADVANCE_NOTE_LIMITS.min || length > ADVANCE_NOTE_LIMITS.max)
            ? invalid('payroll.runs.cut.noteInvalid')
            : null;
        }
      ]
    });
    // The rule a mode needs is checked when the mode changes, not only when its own field does.
    mode.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      for (const control of [rate, amount, note]) control.updateValueAndValidity({ emitEvent: false });
    });
    return { line, mode, rate, amount, note };
  }

  private draftOf(row: CutRow): CutRuleDraft {
    return {
      employeeId: row.line.employeeId,
      mode: (row.mode.value ?? 'GENERAL') as AdvanceMode,
      rateBp: percentToBp(row.rate.value),
      amount: row.amount.value,
      note: row.note.value
    };
  }

  /** UC-PRL-085: the accounts and banks the cut may name, served under `payroll.prepare`; the account of the role is taken when none is saved. */
  private async loadChoices(): Promise<void> {
    try {
      const options = await firstValueFrom(this.api.getPayrollAdvanceOptions());
      this.accounts.set(options.accounts.map((account) => ({ value: account.id, label: `${account.code} ${account.name}` })));
      this.banks.set(options.banks);
      if (!this.account.value) {
        const fallback = cutDefaultAccount(options.accounts);
        if (fallback) this.account.setValue(fallback);
      }
      this.dropBankOfAccount();
    } catch (error) {
      this.fail(toApiError(error));
    }
  }

  /** A bank that books on the chosen account is not offered: the choice is cleared, so the person picks another. */
  private dropBankOfAccount(): void {
    const chosen = this.bank.value;
    if (!chosen) return;
    const found = this.banks().find((bank) => bank.id === chosen);
    if (found && found.ledgerAccountId === this.account.value) this.bank.setValue(null);
  }

  private fail(error: ReturnType<typeof toApiError>): void {
    const params: Record<string, unknown> = { ...error.params };
    // The refusals that name files carry their codes in a list; a rule's refusal carries the file's id, shown as its code.
    if ('employees' in params) params['employees'] = employeesText(params['employees']);
    if ('employee' in params) {
      const found = this.advance()?.employees.find((line) => line.employeeId === params['employee']);
      params['employee'] = found?.employeeCode ?? params['employee'];
    }
    this.failure.set({ key: errorKey(error.code), params });
  }

  private headers() {
    return { 'If-Match': `"${this.run().version}"` };
  }

  /** UC-PRL-081: replaces the whole cut with the form's. */
  protected async save(): Promise<void> {
    if (this.saving() || this.sealing()) return;
    this.general.markAsTouched();
    for (const row of this.rows()) {
      row.rate.markAsTouched();
      row.amount.markAsTouched();
      row.note.markAsTouched();
    }
    const rows = this.rows().map((row) => this.draftOf(row));
    if (this.general.invalid || rows.some((row) => !ruleFits(row))) return;
    this.saving.set(true);
    this.failure.set(null);
    try {
      await firstValueFrom(this.api.setPayrollAdvanceRules({ path: { id: this.run().id }, header: this.headers() }, this.body()));
      this.toast.success(this.translate.instant('payroll.runs.cut.saved'));
      await this.reloadRun()();
    } catch (error) {
      const failure = toApiError(error);
      this.fail(failure);
      if (failure.status === 412) await this.reloadRun()();
    } finally {
      this.saving.set(false);
    }
  }

  /** UC-PRL-082: the person who will send the advance seals the load the server holds. */
  protected async confirmLoad(): Promise<void> {
    if (this.saving() || this.sealing() || this.dirty()) return;
    this.sealing.set(true);
    this.failure.set(null);
    try {
      await firstValueFrom(this.api.confirmPayrollAdvanceLoad({ path: { id: this.run().id }, header: this.headers() }));
      this.toast.success(this.translate.instant('payroll.runs.cut.sealed'));
      await this.reloadRun()();
    } catch (error) {
      const failure = toApiError(error);
      this.fail(failure);
      if (failure.status === 412) await this.reloadRun()();
    } finally {
      this.sealing.set(false);
    }
  }
}
