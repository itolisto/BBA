import { DOCUMENT } from '@angular/common';
import { ChangeDetectionStrategy, Component, OnInit, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { LabourFileResponse, SettlementDraftResponse, SettlementSummaryResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  type ComboOption,
  ComboboxComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PageHeaderComponent,
  SpinnerComponent,
  type StatusTone,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { FILE_STATUS_TONE, type FileStatus } from '../payroll-rules';
import { SettlementForm } from './settlement-form';
import { SettlementPaper } from './settlement-paper';
import { DECISION_TONE, type Decision } from './settlements-rules';

type Selection =
  | { state: 'idle' }
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; file: LabourFileResponse; draft: SettlementDraftResponse | null };

type Drafts =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SettlementSummaryResponse[]; hasNext: boolean };

const SIZE = 25;

/**
 * "Liquidaciones y finiquitos" (`/nomina/liquidaciones`, V338 nomLiquidacionesGT; UC-PRL-036..038, BR-PRL-082): pick an employee, prepare
 * the finiquito draft (the benefits owed at termination, never the wages of the last days, V338:Q10), read the computed table and print
 * it. A finiquito is a draft that posts and pays nothing. The file chosen is in the URL (`?empleado=`), so the list of saved drafts
 * links to it. `payroll.read` sees; saving needs `payroll.employee` (the server decides all the same). Printing is the browser's, from
 * the print layout: only the paper (`bba-settlement-paper`) goes to the sheet.
 */
@Component({
  selector: 'bba-payroll-settlements-page',
  imports: [
    RouterLink,
    ButtonComponent,
    ComboboxComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    PageHeaderComponent,
    SettlementForm,
    SettlementPaper,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header
      class="no-print"
      [title]="'payroll.settlements.title' | translate"
      [subtitle]="'payroll.settlements.subtitle' | translate"
    />

    <div class="layout">
      <aside class="drafts no-print" data-testid="settlement-drafts">
        <h2 class="heading">{{ 'payroll.settlements.drafts.title' | translate }}</h2>
        @switch (drafts().state) {
          @case ('loading') {
            <bba-spinner [label]="'payroll.settlements.drafts.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state [error]="$any(drafts()).error" [compact]="true" (retry)="loadDrafts()" />
          }
          @default {
            @if ($any(drafts()).items.length === 0) {
              <bba-empty-state
                icon="request_quote"
                data-testid="drafts-none"
                [title]="'payroll.settlements.drafts.noneTitle' | translate"
                [body]="'payroll.settlements.drafts.noneBody' | translate"
              />
            } @else {
              <bba-table
                data-testid="drafts-table"
                [label]="'payroll.settlements.drafts.title' | translate"
                [paged]="true"
                [page]="page()"
                [hasNext]="$any(drafts()).hasNext"
                (pageChange)="goToPage($event)"
              >
                <thead>
                  <tr>
                    <th scope="col">{{ 'payroll.settlements.drafts.employee' | translate }}</th>
                    <th scope="col">{{ 'payroll.settlements.drafts.decision' | translate }}</th>
                    <th scope="col" class="num">{{ 'payroll.settlements.drafts.total' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (draft of $any(drafts()).items; track draft.id) {
                    <tr data-testid="draft-row" [attr.data-code]="draft.employeeCode" [class.selected]="draft.employeeId === empleado()">
                      <th scope="row">
                        <a class="link mono" data-testid="draft-link" [routerLink]="[]" [queryParams]="{ empleado: draft.employeeId }">{{
                          draft.employeeCode
                        }}</a>
                        <span class="name text-secondary">{{ draft.employeeName }}</span>
                        <span class="text-caption">{{ date(draft.lastDay) }} · {{ at(draft.savedAt) }}</span>
                      </th>
                      <td>
                        <bba-status-tag
                          [tone]="decisionTone(draft.severanceDecision)"
                          [label]="'payroll.settlements.decision.' + draft.severanceDecision | translate"
                        />
                      </td>
                      <td class="num" data-testid="draft-total">
                        @if (draft.total === null || draft.total === undefined) {
                          <span class="text-secondary">{{ 'payroll.settlements.drafts.notComputed' | translate }}</span>
                        } @else {
                          {{ money(draft.total) }}
                          @if (draft.subtotal) {
                            <span class="text-caption">{{ 'payroll.settlements.drafts.subtotal' | translate }}</span>
                          }
                        }
                        @if (draft.needsReview) {
                          <span class="text-caption review">{{ 'payroll.settlements.drafts.review' | translate }}</span>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          }
        }
      </aside>

      <section class="work">
        <div class="no-print picker">
          <bba-combobox
            data-testid="settlement-employee"
            name="employee"
            [label]="'payroll.settlements.employee' | translate"
            [hint]="'payroll.settlements.employeeHint' | translate"
            [control]="picked"
            [options]="options()"
            [serverFilter]="true"
            (searchChange)="search($event)"
          />
        </div>

        @switch (selection().state) {
          @case ('idle') {
            <bba-empty-state
              class="no-print"
              icon="request_quote"
              data-testid="settlement-idle"
              [title]="'payroll.settlements.idleTitle' | translate"
              [body]="'payroll.settlements.idleBody' | translate"
            />
          }
          @case ('loading') {
            <bba-spinner class="no-print" [label]="'payroll.settlements.loading' | translate" />
          }
          @case ('error') {
            <bba-error-state class="no-print" [error]="$any(selection()).error" (retry)="reload()" />
          }
          @default {
            @if (ready(); as current) {
              <div class="no-print summary" data-testid="settlement-file">
                <span class="mono">{{ current.file.employeeCode }}</span>
                <span>{{ current.file.employee.name }}</span>
                <bba-status-tag [tone]="fileTone(current.file.status)" [label]="'payroll.status.' + current.file.status | translate" />
                <span class="text-secondary">{{ 'payroll.settlements.hired' | translate: { date: date(current.file.hireDate) } }}</span>
              </div>
              @if (!current.draft) {
                <p class="no-print text-secondary" data-testid="settlement-none">{{ 'payroll.settlements.noDraft' | translate }}</p>
              }
              <div class="no-print">
                <bba-settlement-form
                  [fileId]="current.file.id"
                  [hireDate]="current.file.hireDate"
                  [draft]="current.draft"
                  [canSave]="canSave()"
                  (saved)="saved($event)"
                  (reload)="reload()"
                />
              </div>
              @if (current.draft; as draft) {
                <div class="no-print toolbar">
                  <bba-button
                    variant="outlined"
                    icon="print"
                    data-testid="print-settlement"
                    [label]="'payroll.settlements.print' | translate"
                    [disabled]="!draft.computation"
                    (clicked)="print()"
                  />
                </div>
                <bba-settlement-paper [draft]="draft" [company]="company()" />
              }
            }
          }
        }
      </section>
    </div>
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .layout {
      display: grid;
      grid-template-columns: minmax(0, 24rem) minmax(0, 1fr);
      gap: var(--space-5);
      align-items: start;
      @include bp.down(sm) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .drafts,
    .work {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      min-width: 0;
    }
    .heading {
      margin: 0;
      font-size: var(--font-size-subheading);
    }
    .name,
    .text-caption {
      display: block;
      font-weight: var(--font-weight-regular);
    }
    .num {
      text-align: end;
      font-variant-numeric: tabular-nums;
    }
    .review {
      color: var(--danger);
    }
    .selected {
      background: var(--bg-selected);
    }
    .summary {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
    }
    .toolbar {
      display: flex;
      justify-content: flex-end;
    }
    @media print {
      .layout {
        display: block;
      }
    }
  `
})
export class SettlementsPage implements OnInit {
  /** The labour file chosen (`?empleado=`). */
  readonly empleado = input<string | undefined>();

  private readonly api = inject(PrlApi);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);
  private readonly toast = inject(ToastService);
  private readonly document = inject(DOCUMENT);

  protected readonly picked = new FormControl<string | null>(null);
  protected readonly options = signal<readonly ComboOption[]>([]);
  protected readonly selection = signal<Selection>({ state: 'idle' });
  protected readonly drafts = signal<Drafts>({ state: 'loading' });
  protected readonly page = signal(1);
  protected readonly canSave = computed(() => this.session.can('payroll.employee'));
  protected readonly company = computed(() => this.session.me()?.tenant?.name ?? '');
  protected readonly ready = computed(() => {
    const selection = this.selection();
    return selection.state === 'ready' ? selection : null;
  });
  private generation = 0;
  private searching = 0;

  constructor() {
    this.picked.valueChanges.subscribe((id) => {
      if (id && id !== this.empleado()) void this.router.navigate([], { queryParams: { empleado: id }, queryParamsHandling: 'merge' });
    });
    effect(() => {
      const id = this.empleado();
      untracked(() => {
        if (this.picked.value !== (id ?? null)) this.picked.setValue(id ?? null, { emitEvent: false });
        void this.select(id);
      });
    });
  }

  ngOnInit(): void {
    void this.search('');
    void this.loadDrafts();
  }

  protected date(iso: string): string {
    return formatDate(iso);
  }

  protected at(iso: string): string {
    return formatInstant(iso);
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }

  protected decisionTone(decision: string): StatusTone {
    return DECISION_TONE[decision as Decision] ?? 'neutral';
  }

  protected fileTone(status: string): (typeof FILE_STATUS_TONE)[FileStatus] {
    return FILE_STATUS_TONE[status as FileStatus] ?? 'neutral';
  }

  /** The labour files, active or terminated, whose code or name has [q] (the finiquito is the usual case of a `BAJA` file). */
  protected async search(q: string): Promise<void> {
    const generation = ++this.searching;
    try {
      const page = await firstValueFrom(this.api.listLabourFiles({ query: { ...(q.trim() ? { q: q.trim() } : {}), size: 50 } }));
      if (generation !== this.searching) return;
      this.options.set(
        this.withSelected(page.items.map((file) => ({ value: file.id, code: file.employeeCode, label: file.employee.name })))
      );
    } catch {
      if (generation === this.searching) this.options.set(this.withSelected([]));
    }
  }

  private withSelected(options: ComboOption[]): ComboOption[] {
    const current = this.ready()?.file;
    if (!current || options.some((option) => option.value === current.id)) return options;
    return [{ value: current.id, code: current.employeeCode, label: current.employee.name }, ...options];
  }

  protected async loadDrafts(): Promise<void> {
    this.drafts.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listSettlementDrafts({ query: { sort: '-savedAt', size: SIZE, page: this.page() } }));
      this.drafts.set({ state: 'ready', items: answer.items, hasNext: answer.page.hasNext });
    } catch (error) {
      this.drafts.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected goToPage(page: number): void {
    this.page.set(page);
    void this.loadDrafts();
  }

  protected reload(): void {
    void this.select(this.empleado());
  }

  /** Reads the file and its draft; a file with no draft (`404`) shows the empty form. */
  private async select(id: string | undefined): Promise<void> {
    const generation = ++this.generation;
    if (!id) {
      this.selection.set({ state: 'idle' });
      return;
    }
    this.selection.set({ state: 'loading' });
    try {
      const [file, draft] = await Promise.all([
        firstValueFrom(this.api.getLabourFile({ path: { id } })),
        firstValueFrom(this.api.getSettlementDraft({ path: { id } })).catch((error: unknown) => {
          if (toApiError(error).status === 404) return null;
          throw error;
        })
      ]);
      if (generation !== this.generation) return;
      this.selection.set({ state: 'ready', file, draft });
      this.options.update((options) => this.withSelected([...options]));
    } catch (error) {
      if (generation === this.generation) this.selection.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected saved(draft: SettlementDraftResponse): void {
    const current = this.ready();
    if (!current) return;
    this.selection.set({ state: 'ready', file: current.file, draft });
    this.toast.success('payroll.settlements.saved');
    void this.loadDrafts();
  }

  protected print(): void {
    this.document.defaultView?.print();
  }
}
