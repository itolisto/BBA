import { ChangeDetectionStrategy, Component, OnInit, computed, inject, output, signal } from '@angular/core';
import { FormControl } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { DecisionBoardRow } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, OriginNav, IdempotencyKey, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  ButtonToggleGroupComponent,
  type ComboOption,
  ComboboxComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  FieldComponent,
  FiltersBarComponent,
  MoneyInputComponent,
  type RadioOption,
  RadioGroupComponent,
  ReasonComponent,
  SortHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  type ToggleOption,
  formatDate,
  formatInstant
} from '@bba/ui';
import { type DimensionOptions, NO_DIMENSIONS, loadDimensionOptions } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import {
  DECISION_TYPES,
  DEFAULT_SORT,
  type Choice,
  type Decision,
  type DraftValues,
  PAGE_SIZE,
  type Problem,
  batchStanding,
  buildBatch,
  chosenOf,
  decidedOf,
  decisionsOf,
  fieldPathOf,
  noteAllowed,
  noteRequired,
  problemOf,
  reconcile,
  refusalOf,
  resultKey,
  rowKey,
  staleRefusal
} from './decisions-rules';
import { kindKey, reviewLines } from './decisions-review';

/** What a row holds while the person chooses: the choice, the note and the salary typed back, with the row they were chosen on. */
class RowDraft {
  readonly decision = signal<Decision | null>(null);
  /** What the row's radio group holds: `NONE` or the decision (GAP-PAY-06: a choice for one request is a radio, not a filter chip). */
  readonly choice = new FormControl<string>('NONE', { nonNullable: true });
  readonly note = new FormControl('', { nonNullable: true });
  readonly salary = new FormControl<number | null>(null);
  private readonly noteText = signal('');
  private readonly salaryValue = signal<number | null>(null);

  constructor(
    public row: DecisionBoardRow,
    onChoice: (draft: RowDraft) => void
  ) {
    this.choice.valueChanges.subscribe((value) => {
      this.decision.set(value === 'NONE' ? null : (value as Decision));
      onChoice(this);
    });
    this.note.valueChanges.subscribe((value) => this.noteText.set(value));
    this.salary.valueChanges.subscribe((value) => this.salaryValue.set(value));
  }

  values(): DraftValues {
    return { decision: this.decision(), note: this.noteText(), salary: this.salaryValue() };
  }

  reset(): void {
    this.decision.set(null);
    this.choice.setValue('NONE', { emitEvent: false });
    this.note.reset('');
    this.salary.reset(null);
  }
}

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; rows: readonly DecisionBoardRow[]; total: number | null; hasNext: boolean };

/** What a refused batch shows: the request that named it, the refusal's text and the field errors that came with it. */
interface Refusal {
  readonly item: string | null;
  readonly message: string;
  readonly fields: readonly { readonly item: string; readonly text: string }[];
}

interface ReceiptLine {
  readonly id: string;
  readonly request: string;
  readonly result: string;
}

/**
 * Gerencia's board, "Solicitudes de personal" (V338 HR-4; UC-PRL-124, UC-PRL-125, BR-PRL-080): every pay change, file change and staff
 * document waiting in `PENDIENTE`, each with what to review (the request exactly as the API returns it), and one choice per row, saved
 * together: "Guardar decisiones (n)" sends one batch with its own `Idempotency-Key`, and the server applies every item or none. A refusal
 * names the request that caused it, saves nothing and leaves the other choices as they were (a request that moved is the exception:
 * its own choice is dropped, as it was made on what is no longer there). The proposer's own requests are listed with no choice and the
 * reason (BR-APR-002); the API decides it again. The server is the control: the screen only says what the batch will say before it is sent.
 */
@Component({
  selector: 'bba-decision-board',
  imports: [
    RouterLink,
    BannerComponent,
    ButtonComponent,
    ButtonToggleGroupComponent,
    ComboboxComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    FieldComponent,
    FiltersBarComponent,
    MoneyInputComponent,
    RadioGroupComponent,
    ReasonComponent,
    SortHeaderComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="board" data-testid="decision-board">
      <h2 class="heading">
        {{ 'payroll.decisions.title' | translate }}
        @if (total() !== null) {
          <span class="text-secondary" data-testid="board-count">({{ total() }})</span>
        }
      </h2>
      <p class="text-secondary">{{ 'payroll.decisions.subtitle' | translate }}</p>

      <bba-filters-bar [active]="filtersActive()" (clear)="clearFilters()">
        <bba-button-toggle-group
          data-testid="board-types"
          [label]="'payroll.decisions.filters.type' | translate"
          [options]="typeOptions()"
          [selected]="types()"
          (selectedChange)="setTypes($event)"
        />
        <bba-combobox
          data-testid="board-employee"
          name="employee"
          [label]="'payroll.decisions.filters.employee' | translate"
          [control]="employeeControl"
          [options]="employeeOptions()"
          [serverFilter]="true"
          (searchChange)="searchEmployees($event)"
        />
      </bba-filters-bar>

      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'payroll.decisions.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state data-testid="board-error" [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (changedNotice() > 0) {
            <bba-banner tone="warning" data-testid="board-changed">{{
              'payroll.decisions.changed' | translate: { n: changedNotice() }
            }}</bba-banner>
          }
          @if (rows().length === 0) {
            @if (filtersActive()) {
              <bba-empty-state
                icon="filter_alt_off"
                data-testid="board-filtered-empty"
                [title]="'payroll.decisions.filteredNoneTitle' | translate"
                [body]="'payroll.decisions.filteredNoneBody' | translate"
              />
            } @else {
              <bba-empty-state
                icon="inbox"
                data-testid="board-empty"
                [title]="'payroll.decisions.noneTitle' | translate"
                [body]="'payroll.decisions.noneBody' | translate"
              />
            }
          } @else {
            <bba-table
              [stickyFirstColumn]="true"
              [label]="'payroll.decisions.title' | translate"
              [sort]="sort()"
              [paged]="true"
              [page]="page()"
              [hasNext]="hasNext()"
              (sortChange)="setSort($event)"
              (pageChange)="goTo($event)"
            >
              <thead>
                <tr>
                  <th bba-sort-header="type" [label]="'payroll.decisions.columns.request' | translate"></th>
                  <th bba-sort-header="employeeCode" [label]="'payroll.decisions.columns.employee' | translate"></th>
                  <th bba-sort-header="proposedAt" class="hide-sm" [label]="'payroll.decisions.columns.proposed' | translate"></th>
                  <th scope="col">{{ 'payroll.decisions.columns.review' | translate }}</th>
                  <th scope="col">{{ 'payroll.decisions.columns.decision' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (row of rows(); track row.type + row.id) {
                  <tr
                    data-testid="board-row"
                    [attr.data-type]="row.type"
                    [attr.data-id]="row.id"
                    [attr.data-code]="row.employeeCode"
                    [attr.data-kind]="row.kind"
                    [attr.data-own]="row.own"
                  >
                    <td>
                      <span class="text-caption">{{ 'payroll.decisions.types.' + row.type | translate }}</span>
                      <span data-testid="board-request">{{ requestText(row) }}</span>
                    </td>
                    <td class="cell-nowrap">
                      <a
                        class="link mono"
                        data-testid="board-link"
                        [state]="origin.from()"
                        [routerLink]="['/nomina/expedientes', row.employeeId]"
                        [queryParams]="{ vista: view(row) }"
                        >{{ row.employeeCode }}</a
                      >
                    </td>
                    <td class="hide-sm" data-testid="board-proposed" [attr.data-proposer]="row.proposedBy.id">
                      <span>{{ row.own ? (proposer(row) | translate) : (row.proposedBy.name ?? (proposer(row) | translate)) }}</span>
                      <span class="text-caption">{{ instant(row.proposedAt) }}</span>
                    </td>
                    <td class="review-cell">
                      <dl class="review" data-testid="board-review">
                        @for (line of lines(row); track line.id) {
                          <div class="line" [attr.data-field]="line.id">
                            <dt>{{ line.label }}</dt>
                            @if (line.value !== undefined) {
                              <dd data-testid="review-value" [class.fit]="(line.value?.length ?? 0) <= 24">{{ line.value }}</dd>
                            } @else {
                              <dd>
                                <span class="text-secondary" data-testid="review-before" [class.fit]="(line.before?.length ?? 0) <= 24">{{
                                  line.before
                                }}</span>
                                <span aria-hidden="true"> → </span>
                                <span class="sr-only">{{ 'payroll.decisions.review.arrow' | translate }}</span>
                                <span data-testid="review-after" [class.fit]="(line.after?.length ?? 0) <= 24">{{ line.after }}</span>
                              </dd>
                            }
                          </div>
                        }
                      </dl>
                    </td>
                    <td>
                      <div class="decision">
                        @if (row.decidable) {
                          @let draft = draftOf(row);
                          <bba-radio-group
                            data-testid="board-choice"
                            [label]="'payroll.decisions.choiceFor' | translate: { request: requestText(row) }"
                            [options]="choiceOptions(row)"
                            [control]="draft.choice"
                          />
                          @if (draft.decision(); as decision) {
                            @if (decision === 'AUTORIZAR' && row.salaryTypedBack) {
                              <bba-money-input
                                data-testid="board-salary"
                                name="salary"
                                [label]="'payroll.decisions.salary' | translate"
                                [hint]="'payroll.decisions.salaryHint' | translate"
                                [control]="draft.salary"
                              />
                            }
                            @if (noteAllowed(row.type, decision)) {
                              <bba-field
                                data-testid="board-note"
                                name="note"
                                [label]="(required(decision) ? 'payroll.decisions.note' : 'payroll.decisions.noteOptional') | translate"
                                [control]="draft.note"
                                [maxLength]="300"
                              />
                            }
                            @if (problemText(row, draft); as problem) {
                              <p
                                class="problem"
                                data-testid="board-problem"
                                role="status"
                                [class.typed]="draft.note.touched || draft.salary.touched"
                              >
                                {{ problem }}
                              </p>
                            }
                            <p class="text-secondary preview" data-testid="board-preview">
                              {{ 'payroll.decisions.preview.' + decision | translate }}
                            </p>
                          }
                        } @else {
                          <bba-status-tag data-testid="board-waiting" tone="warning" [label]="'payroll.decisions.waiting' | translate" />
                          <p class="text-secondary preview" data-testid="board-own">{{ 'payroll.decisions.own' | translate }}</p>
                        }
                      </div>
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }

          @if (refusal(); as refused) {
            <bba-banner tone="danger" data-testid="board-refused">
              <strong>{{ 'payroll.decisions.refused' | translate }}</strong>
              @if (refused.item) {
                <span data-testid="board-refused-item"> {{ refused.item }}:</span>
              }
              <span data-testid="board-refused-message"> {{ refused.message }}</span>
              @for (field of refused.fields; track $index) {
                <span class="field-error" data-testid="board-refused-field">{{ field.item }}: {{ field.text }}</span>
              }
            </bba-banner>
          }
          @if (receipt().length > 0) {
            <bba-banner tone="success" data-testid="board-receipt">
              <strong>{{ 'payroll.decisions.receiptTitle' | translate }}</strong>
              <ul class="receipt">
                @for (line of receipt(); track line.id) {
                  <li data-testid="receipt-line">
                    <span class="mono">{{ line.request }}</span> {{ line.result }}
                  </li>
                }
              </ul>
            </bba-banner>
          }

          @if (rows().length > 0 || standing().count > 0) {
            <div class="save">
              <bba-button
                variant="filled"
                icon="task_alt"
                data-testid="board-save"
                [loading]="saving()"
                [disabled]="!canSave()"
                [label]="
                  (standing().count > 0 ? 'payroll.decisions.saveCount' : 'payroll.decisions.save') | translate: { n: standing().count }
                "
                (clicked)="save()"
              />
              <bba-reason data-testid="board-save-hint" [text]="saveHint()" />
            </div>
          }
        }
      }
    </section>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: block;
    }
    .board {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .text-caption {
      display: block;
    }
    .review {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
      margin: 0;
    }
    .line {
      display: grid;
      grid-template-columns: minmax(6rem, 10rem) minmax(0, 1fr);
      gap: var(--space-2);
    }
    .line dt {
      color: var(--text-secondary);
    }
    .line dd {
      margin: 0;
      overflow-wrap: break-word;
    }
    .fit {
      white-space: nowrap;
    }
    .review-cell {
      min-inline-size: 18rem;
    }
    .decision {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      min-width: 16rem;
    }
    .problem {
      margin: 0;
      color: var(--text-secondary);
    }
    .problem.typed {
      color: var(--danger);
    }
    .preview {
      margin: 0;
    }
    .receipt {
      margin: var(--space-1) 0 0;
      padding-inline-start: var(--space-4);
    }
    .field-error {
      display: block;
    }
    .save {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class DecisionBoard implements OnInit {
  protected readonly origin = inject(OriginNav);
  private readonly api = inject(PrlApi);
  private readonly dim = inject(DimApi);
  private readonly translate = inject(TranslateService);
  private readonly toast = inject(ToastService);

  /** Fires after a batch was saved, so the page's other trays are read again. */
  readonly saved = output<void>();
  /** The requests waiting, with no filter on (the Autorizaciones page counts what waits). */
  readonly counted = output<number>();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly types = signal<readonly string[]>([]);
  protected readonly employeeControl = new FormControl<string | null>(null);
  protected readonly employeeOptions = signal<readonly ComboOption[]>([]);
  protected readonly sort = signal(DEFAULT_SORT);
  protected readonly page = signal(1);
  protected readonly saving = signal(false);
  protected readonly refusal = signal<Refusal | null>(null);
  protected readonly receipt = signal<readonly ReceiptLine[]>([]);
  protected readonly changedNotice = signal(0);
  private readonly employeeId = signal<string | null>(null);
  private readonly dimensions = signal<DimensionOptions>(NO_DIMENSIONS);

  /** The drafts by request, a plain map: `drafts` changes whenever one is added or dropped, the draft's own signals when it is edited. */
  private readonly held = new Map<string, RowDraft>();
  private readonly draftsVersion = signal(0);
  private readonly key = new IdempotencyKey();
  private lastBody = '';
  /** The batch as last sent, so a refusal's index names the draft it came from. */
  private sent: readonly DecisionBoardRow[] = [];
  private searching = 0;
  private reading = 0;

  protected readonly rows = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.rows : [];
  });
  protected readonly total = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.total : null;
  });
  protected readonly hasNext = computed(() => {
    const load = this.load();
    return load.state === 'ready' && load.hasNext;
  });
  protected readonly typeOptions = computed<ToggleOption[]>(() =>
    DECISION_TYPES.map((type) => ({ value: type, label: this.translate.instant(`payroll.decisions.types.${type}`) as string }))
  );
  protected readonly filtersActive = computed(() => this.types().length > 0 || this.employeeId() !== null);

  /** The choices of every draft, those on other pages included, in the order they were first read. */
  protected readonly choices = computed<Choice[]>(() => {
    this.draftsVersion();
    return [...this.held.values()].map((draft) => ({ row: draft.row, draft: draft.values() }));
  });
  protected readonly standing = computed(() => batchStanding(this.choices()));
  protected readonly canSave = computed(() => {
    const standing = this.standing();
    return !this.saving() && standing.count > 0 && standing.problems === 0 && !standing.tooMany;
  });
  protected readonly saveHint = computed(() => {
    const standing = this.standing();
    if (standing.count === 0) return 'payroll.decisions.saveHint';
    if (standing.tooMany) return 'payroll.decisions.tooMany';
    return standing.problems > 0 ? 'payroll.decisions.saveFix' : null;
  });

  protected readonly noteAllowed = noteAllowed;

  constructor() {
    this.employeeControl.valueChanges.subscribe((value) => {
      if (value === this.employeeId()) return;
      this.employeeId.set(value);
      this.page.set(1);
      void this.reload();
    });
  }

  ngOnInit(): void {
    void this.searchEmployees('');
    void this.loadDimensions();
    void this.reload();
  }

  private async loadDimensions(): Promise<void> {
    try {
      this.dimensions.set(await loadDimensionOptions(this.dim));
    } catch {
      this.dimensions.set(NO_DIMENSIONS);
    }
  }

  protected async searchEmployees(q: string): Promise<void> {
    const generation = ++this.searching;
    try {
      const answer = await firstValueFrom(this.api.listLabourFiles({ query: { ...(q.trim() ? { q: q.trim() } : {}), size: 50 } }));
      if (generation !== this.searching) return;
      this.employeeOptions.set(answer.items.map((file) => ({ value: file.id, code: file.employeeCode, label: file.employee.name })));
    } catch {
      if (generation === this.searching) this.employeeOptions.set([]);
    }
  }

  /**
   * Reads the board (UC-PRL-124) with the filters, sort and page. The rows shown stay while it reads again. Choices follow
   * [reconcile]; [dropKey] is a request a refusal said had moved.
   */
  protected async reload(dropKey: string | null = null): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    const generation = ++this.reading;
    try {
      const answer = await firstValueFrom(
        this.api.listPayrollDecisions({
          query: {
            ...(this.types().length > 0 ? { type: this.types() as DecisionBoardRow['type'][] } : {}),
            ...(this.employeeId() ? { employeeId: this.employeeId() as string } : {}),
            sort: this.sort(),
            page: this.page(),
            size: PAGE_SIZE
          }
        })
      );
      // A slower answer to an older request never replaces a newer one.
      if (generation !== this.reading) return;
      this.ingest(answer.items, dropKey, !this.filtersActive() && this.page() === 1 && !answer.page.hasNext);
      this.load.set({ state: 'ready', rows: answer.items, total: answer.page.total ?? null, hasNext: answer.page.hasNext });
      if (!this.filtersActive()) this.counted.emit(answer.page.total ?? answer.items.length);
    } catch (error) {
      if (generation === this.reading) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** Makes a draft for every row read and drops the choices whose row moved or is gone (the person reviews a moved request again). */
  private ingest(rows: readonly DecisionBoardRow[], dropKey: string | null, complete: boolean): void {
    if (dropKey) this.held.delete(dropKey);
    const chosen = new Map<string, number>();
    for (const [key, draft] of this.held) if (draft.decision() !== null) chosen.set(key, draft.row.version);
    const result = reconcile(chosen, rows, complete);
    for (const key of result.changed) this.held.get(key)?.reset();
    for (const key of result.gone) this.held.delete(key);
    for (const row of rows) {
      const key = rowKey(row);
      const draft = this.held.get(key);
      if (draft) draft.row = row;
      else if (row.decidable) this.held.set(key, new RowDraft(row, (changed) => this.chose(changed)));
    }
    this.changedNotice.set(result.changed.length);
    this.draftsVersion.update((value) => value + 1);
  }

  /** The draft of a row; one made now when the row is on the page before the next read made its own (a refusal or a reload dropped it). */
  protected draftOf(row: DecisionBoardRow): RowDraft {
    const key = rowKey(row);
    let draft = this.held.get(key);
    if (!draft) {
      draft = new RowDraft(row, (changed) => this.chose(changed));
      this.held.set(key, draft);
    }
    return draft;
  }

  protected setTypes(types: readonly string[]): void {
    this.types.set(types);
    this.page.set(1);
    void this.reload();
  }

  protected setSort(sort: string): void {
    this.sort.set(sort);
    this.page.set(1);
    void this.reload();
  }

  protected goTo(page: number): void {
    this.page.set(page);
    void this.reload();
  }

  protected clearFilters(): void {
    this.types.set([]);
    this.employeeControl.setValue(null, { emitEvent: false });
    this.employeeId.set(null);
    this.page.set(1);
    void this.reload();
  }

  protected choiceOptions(row: DecisionBoardRow): RadioOption[] {
    const t = (key: string) => this.translate.instant(`payroll.decisions.choice.${key}`) as string;
    return [{ value: 'NONE', label: t('NONE') }, ...decisionsOf(row.type).map((decision) => ({ value: decision, label: t(decision) }))];
  }

  /** A radio of a row was chosen: the batch's standing is read again and the last receipt and refusal are put away. */
  private chose(_draft: RowDraft): void {
    this.receipt.set([]);
    this.refusal.set(null);
    this.draftsVersion.update((version) => version + 1);
  }

  protected required(decision: Decision): boolean {
    return noteRequired(decision);
  }

  protected problemText(row: DecisionBoardRow, draft: RowDraft): string | null {
    const problem: Problem | null = problemOf(row, draft.values());
    return problem ? (this.translate.instant(`payroll.decisions.problems.${problem}`) as string) : null;
  }

  protected lines(row: DecisionBoardRow) {
    return reviewLines(row, (key, params) => this.translate.instant(key, params) as string, this.dimensions());
  }

  /** The request as its row and the result read it: a file change's folio, else its kind and employee. */
  protected requestText(row: DecisionBoardRow): string {
    const kind = this.translate.instant(kindKey(row)) as string;
    return row.number ? `${row.number} · ${kind}` : `${kind} · ${row.employeeCode}`;
  }

  protected view(row: DecisionBoardRow): string {
    return row.type === 'STAFF_DOCUMENT' ? 'documentos' : 'cambios';
  }

  /** The key of who proposed the request: the board only has the person's id, so it says "Usted" for the caller's own. */
  protected proposer(row: DecisionBoardRow): string {
    return row.own ? 'payroll.decisions.proposer.own' : 'payroll.decisions.proposer.other';
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** UC-PRL-125: one batch, every item applied or none. The key stays for a retry of the same body, and is new for another. */
  protected async save(): Promise<void> {
    if (!this.canSave()) return;
    const choices = this.choices();
    const items = buildBatch(choices);
    this.sent = chosenOf(choices).map((choice) => choice.row);
    const body = JSON.stringify(items);
    if (body !== this.lastBody) {
      this.key.renew();
      this.lastBody = body;
    }
    this.saving.set(true);
    this.refusal.set(null);
    this.receipt.set([]);
    try {
      const answer = await firstValueFrom(this.api.savePayrollDecisions({ header: { 'Idempotency-Key': this.key.current() } }, { items }));
      this.key.renew();
      this.lastBody = '';
      await this.afterSaved(decidedOf(answer));
    } catch (error) {
      await this.refused(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  private async afterSaved(decided: ReturnType<typeof decidedOf>): Promise<void> {
    const lines: ReceiptLine[] = [];
    for (const item of decided) {
      const key = rowKey(item as { type: DecisionBoardRow['type']; id: string });
      const row = this.held.get(key)?.row;
      lines.push({
        id: item.id,
        request: row ? this.requestText(row) : item.id,
        result: this.resultText(item)
      });
      this.held.delete(key);
    }
    this.draftsVersion.update((value) => value + 1);
    this.toast.success('payroll.decisions.saved', { n: decided.length });
    await this.reload();
    this.receipt.set(lines);
    this.saved.emit();
  }

  private resultText(item: ReturnType<typeof decidedOf>[number]): string {
    const text = this.translate.instant(`payroll.decisions.result.${resultKey(item)}`) as string;
    if (item.type === 'PAY_CHANGE' && item.status === 'APROBADO' && item.effectiveFrom) {
      return `${text} ${this.translate.instant('payroll.decisions.effective', { date: formatDate(item.effectiveFrom) })}`;
    }
    return text;
  }

  /** Shows the batch's refusal with the request it names; a request that moved is dropped from the choices and the board is read again. */
  private async refused(failure: ApiError): Promise<void> {
    const named = refusalOf(failure.params);
    const row = (index: number | null) => (index === null ? undefined : this.sent[index]);
    const byParams = named.type && named.id ? this.held.get(`${named.type}:${named.id}`)?.row : undefined;
    const failed = byParams ?? row(named.item);
    const label = (index: number): string => {
      const found = row(index);
      return found ? this.requestText(found) : '';
    };
    const params = { ...failure.params, fields: Array.isArray(failure.params['fields']) ? failure.params['fields'].join(', ') : '' };
    this.refusal.set({
      item: failed ? this.requestText(failed) : null,
      message: this.translate.instant(errorKey(failure.code), params) as string,
      fields: failure.fieldErrors.flatMap((error) => {
        const path = fieldPathOf(error.field);
        if (!path) return [];
        const text = this.translate.instant(fieldErrorKey(error.code), error.params) as string;
        return [{ item: label(path.item), text: `${this.translate.instant(`payroll.decisions.fields.${path.field}`)}: ${text}` }];
      })
    });
    if (staleRefusal(failure.code)) await this.reload(failed ? rowKey(failed) : null);
  }
}
