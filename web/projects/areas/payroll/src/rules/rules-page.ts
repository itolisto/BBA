import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { MatDialog } from '@angular/material/dialog';
import type { LegalParameterItem, LegalParametersResponse, PayrollSettingsResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { type ApiError, SessionStore, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { debounceTime, filter, firstValueFrom } from 'rxjs';
import { parameterName, parameterNames, parameterValue } from '../payroll-rules';
import { SettingsDialog, type SettingsDialogData } from './settings-dialog';

type Load =
  | { state: 'loading' }
  | { state: 'error'; error: ApiError }
  | { state: 'ready'; parameters: LegalParametersResponse; settings: PayrollSettingsResponse };

/**
 * "Reglas Guatemala" (UC-PRL-002, UC-PRL-001; V231's `btRulesPanel`): the legal parameters in force on a date (today in Guatemala by
 * default), each with its value in its unit, its dates, rule, citation and review state, "Pendiente de revisión" until a reviewer
 * signs it (BR-PRL-038), and the keys with no value that date; beside them the company's own policy, changed by "Editar política"
 * (UC-PRL-041) for who holds `payroll.settings`.
 */
@Component({
  selector: 'bba-rules-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    DateInputComponent,
    KeyValueComponent,
    BannerComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.rules.title' | translate" [subtitle]="'payroll.rules.subtitle' | translate" />

    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'payroll.rules.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <bba-card [heading]="'payroll.rules.policy' | translate">
          <p class="text-secondary note">{{ 'payroll.rules.policyNote' | translate }}</p>
          <p class="text-secondary note" data-testid="provisions-note">{{ 'payroll.rules.provisionsNote' | translate }}</p>
          <bba-key-value data-testid="policy" [items]="policy()" />
          <p class="text-secondary note" data-testid="policy-changed">{{ changed() }}</p>
          @if (session.can('payroll.settings')) {
            <div footer>
              <bba-button
                variant="outlined"
                icon="edit"
                data-testid="edit-policy"
                [label]="'payroll.rules.editPolicy' | translate"
                (clicked)="editPolicy()"
              />
            </div>
          }
        </bba-card>

        <bba-card [heading]="'payroll.rules.legal' | translate">
          <div class="toolbar">
            <bba-date-input
              class="date"
              data-testid="rules-date"
              name="fecha"
              [label]="'payroll.rules.date' | translate"
              [control]="date"
            />
          </div>
          <p class="text-secondary note">{{ 'payroll.rules.legalNote' | translate }}</p>
          @if (missing().length > 0) {
            <bba-banner tone="warning" data-testid="missing">
              <strong>{{ 'payroll.rules.missingTitle' | translate }}.</strong>
              {{ 'payroll.rules.missing' | translate: { keys: missingNames() } }}
            </bba-banner>
          }
          <bba-table data-testid="legal-parameters" [label]="'payroll.rules.legal' | translate" [stickyFirstColumn]="true">
            <thead>
              <tr>
                <th scope="col">{{ 'payroll.rules.key' | translate }}</th>
                <th scope="col" class="num">{{ 'payroll.rules.value' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.rules.from' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'payroll.rules.to' | translate }}</th>
                <th scope="col" class="citation hide-sm">{{ 'payroll.rules.citation' | translate }}</th>
                @if (showCode()) {
                  <th scope="col" class="hide-sm">{{ 'payroll.rules.code' | translate }}</th>
                }
                <th scope="col" class="review">{{ 'payroll.rules.review' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of items(); track row.key) {
                <tr [attr.data-key]="row.key">
                  <th scope="row" data-testid="parameter-name">{{ name(row.key) }}</th>
                  <td class="num" data-testid="parameter-value">{{ value(row) }}</td>
                  <td class="hide-sm cell-nowrap">{{ day(row.validFrom) }}</td>
                  <td class="hide-sm cell-nowrap">{{ row.validTo ? day(row.validTo) : '—' }}</td>
                  <td class="citation hide-sm">{{ row.citation }}</td>
                  @if (showCode()) {
                    <td class="hide-sm mono" data-testid="parameter-code">{{ row.key }}</td>
                  }
                  <td>
                    <bba-status-tag
                      data-testid="parameter-review"
                      [tone]="row.review === 'FIRMADO' ? 'success' : 'warning'"
                      [label]="'payroll.rules.reviewState.' + row.review | translate"
                    />
                    @if (row.review === 'FIRMADO' && row.reviewedBy) {
                      <span class="text-secondary signed">{{
                        'payroll.rules.signedBy' | translate: { who: row.reviewedBy, date: row.reviewedOn ? day(row.reviewedOn) : '—' }
                      }}</span>
                    }
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
        </bba-card>
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .toolbar {
      display: flex;
      gap: var(--space-3);
    }
    .date {
      flex: 0 0 14rem;
    }
    .note {
      margin: 0 0 var(--space-3);
    }
    .citation {
      min-inline-size: 16rem;
    }
    .review {
      white-space: nowrap;
    }
    .signed {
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
export class RulesPage implements OnInit {
  private readonly api = inject(PrlApi);
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly session = inject(SessionStore);

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly date = new FormControl(todayInGuatemala(), { nonNullable: true });
  private generation = 0;

  protected readonly items = computed<LegalParameterItem[]>(() => {
    const load = this.load();
    return load.state === 'ready' ? load.parameters.items : [];
  });
  protected readonly missing = computed<string[]>(() => {
    const load = this.load();
    return load.state === 'ready' ? load.parameters.missing : [];
  });
  private readonly settings = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.settings : null;
  });

  protected readonly policy = computed<KeyValueItem[]>(() => {
    const s = this.settings();
    if (!s) return [];
    // T-PRL P4 (UC-PRL-041): the employer's number at IGSS.
    const employerIgss = s.employerIgssNumber;
    return [
      { label: this.t('settings.hourDivisor'), value: String(s.hourDivisor) },
      { label: this.t('settings.defaultFrequency'), value: this.translate.instant(`payroll.frequency.${s.defaultFrequency}`) as string },
      { label: this.t('settings.employerIgssNumber'), value: employerIgss ?? '—', mono: !!employerIgss }
    ];
  });

  protected readonly changed = computed(() => {
    const s = this.settings();
    if (!s) return '';
    return s.version === 0 || !s.updatedAt ? this.t('neverChanged') : this.t('changedAt', { date: formatInstant(s.updatedAt) });
  });

  ngOnInit(): void {
    this.date.valueChanges
      .pipe(
        debounceTime(200),
        filter((value) => value !== ''),
        takeUntilDestroyed(this.destroy)
      )
      .subscribe(() => void this.reload());
    void this.reload();
  }

  /** The "Código" column is for administrators and auditors only (UX-6): who may read the audit log. */
  protected readonly showCode = computed(() => this.session.can('audit.read'));
  protected readonly missingNames = computed(() => parameterNames(this.translate, this.missing()));

  protected name(key: string): string {
    return parameterName(this.translate, key);
  }

  protected value(row: LegalParameterItem): string {
    const shown = parameterValue(row.value, row.unit);
    return this.translate.instant(shown.key, { value: shown.value }) as string;
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const [parameters, settings] = await Promise.all([
        firstValueFrom(this.api.listLegalParameters({ query: { date: this.date.value || todayInGuatemala() } })),
        firstValueFrom(this.api.getPayrollSettings())
      ]);
      if (generation === this.generation) this.load.set({ state: 'ready', parameters, settings });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-PRL-041. */
  protected async editPolicy(): Promise<void> {
    const s = this.settings();
    if (!s) return;
    // write-lock-ignore: the dialog's answer is put on the page as it closes; nothing is read again, so nothing is left stale
    const saved = await firstValueFrom(
      this.dialog
        .open<SettingsDialog, SettingsDialogData, PayrollSettingsResponse>(SettingsDialog, {
          ...dialogSize('sm'),
          data: { settings: s },
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('payroll.rules.dialog.saved');
    const load = this.load();
    if (load.state === 'ready') this.load.set({ ...load, settings: saved });
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`payroll.rules.${key}`, params) as string;
  }
}
