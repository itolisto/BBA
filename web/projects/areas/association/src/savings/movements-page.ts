import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { RouterLink } from '@angular/router';
import type { LedgerRow, SavingBalances } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { IdempotencyKey, OriginNav, SessionStore, errorKey, fieldErrorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  DateInputComponent,
  EmptyStateComponent,
  FieldComponent,
  KpiTileComponent,
  MoneyInputComponent,
  PageHeaderComponent,
  type SelectOption,
  SelectComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatDate,
  formatMoney,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { CHANNELS, MOVEMENT_KINDS } from './savings-rules';
import { MemberPicker } from './member-picker';

const RECENT = 8;

type Kind = (typeof MOVEMENT_KINDS)[number];
type Channel = (typeof CHANNELS)[number];

/**
 * "Otros aportes y retiros" (UC-ASO-021): the money a member deposits to, or withdraws from, its ordinary or extraordinary savings
 * outside payroll, by cash desk, bank or transfer. The member's balances show beside the form so a withdrawal is judged against
 * them; the server alone refuses one that would take a balance below zero on some date (BR-ASO-008) and says which date.
 * `?socio=<id>` names the member (the member's card). Needs `association_saving.create`: without it the page says so.
 */
@Component({
  selector: 'bba-movements-page',
  imports: [
    RouterLink,
    ReactiveFormsModule,
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    DateInputComponent,
    EmptyStateComponent,
    FieldComponent,
    KpiTileComponent,
    MoneyInputComponent,
    SelectComponent,
    StatusTagComponent,
    TableComponent,
    MemberPicker,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'association.movements.title' | translate" [subtitle]="'association.movements.subtitle' | translate" />

    @if (!session.can('association_saving.create')) {
      <bba-empty-state
        icon="lock"
        data-testid="movements-forbidden"
        [title]="'association.movements.forbidden.title' | translate"
        [body]="'association.movements.forbidden.body' | translate"
      />
    } @else {
      @if (balances(); as balances) {
        <bba-card [heading]="'association.movements.balances' | translate" data-testid="movement-balances">
          <div class="tiles">
            <bba-kpi-tile
              data-testid="balance-ordinary"
              [label]="'association.savings.balances.ordinary' | translate"
              [value]="money(balances.ordinary)"
            />
            <bba-kpi-tile
              data-testid="balance-extraordinary"
              [label]="'association.savings.balances.extraordinary' | translate"
              [value]="money(balances.extraordinary)"
            />
            <bba-kpi-tile
              data-testid="balance-own"
              [label]="'association.savings.balances.own' | translate"
              [value]="money(balances.own)"
            />
          </div>
          <div class="actions">
            <a
              class="link"
              data-testid="member-link"
              [routerLink]="['/asociacion/socios', form.controls.memberId.value]"
              [state]="origin.from()"
            >
              {{ 'association.movements.openMember' | translate }}
            </a>
          </div>
        </bba-card>
      }

      <bba-card [heading]="'association.movements.form' | translate">
        <form [formGroup]="form" (ngSubmit)="save()" novalidate>
          <div class="form-stack">
            <bba-member-picker
              data-testid="movement-member"
              [label]="'association.savings.fields.member' | translate"
              [control]="form.controls.memberId"
              [preselected]="socio() ?? null"
            />
            <div class="row">
              <bba-select
                data-testid="movement-kind"
                [label]="'association.savings.fields.kind' | translate"
                [control]="form.controls.kind"
                [options]="kindOptions"
              />
              <bba-select
                data-testid="movement-channel"
                [label]="'association.movements.channel' | translate"
                [control]="form.controls.channel"
                [options]="channelOptions"
              />
            </div>
            <div class="row">
              <bba-date-input
                name="date"
                [label]="'association.savings.fields.date' | translate"
                [max]="today"
                [control]="form.controls.date"
              />
              <bba-field
                name="reference"
                [label]="'association.savings.fields.reference' | translate"
                [hint]="'association.movements.referenceHint' | translate"
                [control]="form.controls.reference"
                [maxLength]="60"
              />
            </div>
            <div class="row">
              <bba-money-input
                name="ordinary"
                [label]="'association.savings.fields.ordinary' | translate"
                [control]="form.controls.ordinary"
              />
              <bba-money-input
                name="extraordinary"
                [label]="'association.savings.fields.extraordinary' | translate"
                [control]="form.controls.extraordinary"
              />
            </div>
          </div>
          @if (failure(); as failure) {
            <div class="form-error" role="alert" data-testid="movement-error">
              <span>{{ failure.key | translate: failure.params }}</span>
            </div>
          }
          <div class="actions">
            <bba-button
              type="submit"
              variant="filled"
              icon="check"
              data-testid="save-movement"
              [label]="'association.movements.save' | translate"
              [loading]="saving()"
            />
          </div>
        </form>
      </bba-card>

      @if (recent().length > 0) {
        <bba-card [heading]="'association.movements.recent' | translate" data-testid="movement-recent">
          <bba-table [label]="'association.movements.recent' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'association.savings.fields.number' | translate }}</th>
                <th scope="col">{{ 'association.savings.fields.date' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.savings.fields.kind' | translate }}</th>
                <th scope="col" class="num">{{ 'association.savings.fields.ordinary' | translate }}</th>
                <th scope="col" class="num">{{ 'association.savings.fields.extraordinary' | translate }}</th>
                <th scope="col">{{ 'association.savings.fields.state' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (row of recent(); track row.saving.id) {
                <tr [attr.data-number]="row.saving.number">
                  <th scope="row" class="mono cell-nowrap">{{ row.saving.number }}</th>
                  <td class="cell-nowrap">{{ day(row.saving.date) }}</td>
                  <td class="hide-sm">{{ 'association.savings.kind.' + row.saving.kind | translate }}</td>
                  <td class="num cell-nowrap">{{ money(row.saving.ordinary) }}</td>
                  <td class="num cell-nowrap">{{ money(row.saving.extraordinary) }}</td>
                  <td>
                    <bba-status-tag
                      [tone]="row.saving.status === 'REGISTRADO' ? 'success' : 'neutral'"
                      [label]="'association.savings.status.' + row.saving.status | translate"
                    />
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
    form {
      display: block;
    }
    .row {
      display: grid;
      grid-template-columns: repeat(2, minmax(0, 1fr));
      gap: var(--space-3);
      @include bp.down(xs) {
        grid-template-columns: minmax(0, 1fr);
      }
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 12rem), 1fr));
      gap: var(--space-3);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin-top: var(--space-3);
    }
    .form-error {
      margin-top: var(--space-4);
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    .hide-sm {
      @include bp.down(sm) {
        display: none;
      }
    }
  `
})
export class MovementsPage implements OnInit {
  readonly socio = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly destroy = inject(DestroyRef);
  protected readonly origin = inject(OriginNav);
  protected readonly session = inject(SessionStore);
  private key = new IdempotencyKey();

  protected readonly today = todayInGuatemala();
  protected readonly kindOptions: SelectOption[] = MOVEMENT_KINDS.map((value) => ({
    value,
    label: this.translate.instant(`association.movements.kind.${value}`) as string
  }));
  protected readonly channelOptions: SelectOption[] = CHANNELS.map((value) => ({
    value,
    label: this.translate.instant(`association.movements.channelName.${value}`) as string
  }));
  protected readonly form = new FormGroup({
    memberId: new FormControl<string | null>(null, { validators: [Validators.required] }),
    kind: new FormControl<string | null>(null, { validators: [Validators.required] }),
    channel: new FormControl<string | null>(null, { validators: [Validators.required] }),
    date: new FormControl(this.today, { nonNullable: true, validators: [Validators.required] }),
    reference: new FormControl('', { nonNullable: true, validators: [Validators.required, Validators.maxLength(60)] }),
    ordinary: new FormControl<number | null>(null),
    extraordinary: new FormControl<number | null>(null)
  });
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  /** The chosen member's balances, beside the form; null while none is chosen or they are not read. */
  protected readonly balances = signal<SavingBalances | null>(null);
  /** The member's latest records, newest first, to check what was just entered. */
  protected readonly recent = signal<LedgerRow[]>([]);
  private generation = 0;

  ngOnInit(): void {
    const member = this.socio();
    if (member) this.form.controls.memberId.setValue(member);
    this.form.controls.memberId.valueChanges.pipe(takeUntilDestroyed(this.destroy)).subscribe(() => void this.loadBalances());
    void this.loadBalances();
  }

  protected money(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected day(iso: string): string {
    return formatDate(iso);
  }

  private async loadBalances(): Promise<void> {
    const id = this.form.controls.memberId.value;
    const generation = ++this.generation;
    if (!id) {
      this.balances.set(null);
      this.recent.set([]);
      return;
    }
    try {
      const ledger = await firstValueFrom(this.api.getAssociationMemberSavings({ path: { id } }));
      if (generation === this.generation) {
        this.balances.set(ledger.balances);
        this.recent.set(ledger.items.slice(0, RECENT));
      }
    } catch {
      // The balances are a help beside the form: without them the form still works and the server decides.
      if (generation === this.generation) {
        this.balances.set(null);
        this.recent.set([]);
      }
    }
  }

  protected async save(): Promise<void> {
    if (this.saving()) return;
    this.form.markAllAsTouched();
    const raw = this.form.getRawValue();
    this.failure.set(null);
    if (!raw.ordinary && !raw.extraordinary) {
      this.failure.set({ key: 'association.movements.needAmount', params: {} });
      return;
    }
    if (this.form.invalid) return;
    this.saving.set(true);
    try {
      const saved = await firstValueFrom(
        this.api.createAssociationSavingMovement(
          { path: { id: raw.memberId! }, header: { 'Idempotency-Key': this.key.current() } },
          {
            kind: raw.kind as Kind,
            channel: raw.channel as Channel,
            date: raw.date,
            reference: raw.reference.trim(),
            ordinary: raw.ordinary ?? 0,
            extraordinary: raw.extraordinary ?? 0
          }
        )
      );
      this.key.renew();
      this.toast.success(`association.movements.saved.${saved.kind}`, { number: saved.number });
      this.form.patchValue({ reference: '', ordinary: null, extraordinary: null });
      this.form.controls.reference.markAsUntouched();
      this.form.controls.reference.markAsPristine();
      await this.loadBalances();
    } catch (error) {
      this.fail(toApiError(error));
    } finally {
      this.saving.set(false);
    }
  }

  private fail(failure: ReturnType<typeof toApiError>): void {
    if (failure.code === 'ASO_SAVING_BELOW_ZERO') {
      this.failure.set({
        key: `association.savings.errors.belowZero.${String(failure.params['kind'])}`,
        params: { date: formatDate(String(failure.params['date'] ?? '')) }
      });
    } else if (failure.code === 'ASO_MEMBER_DATES_INVALID') {
      this.failure.set({
        key:
          failure.params['rule'] === 'SAVING_BEFORE_AFFILIATION' ? 'association.savings.errors.beforeAffiliation' : errorKey(failure.code),
        params: {}
      });
    } else if (failure.fieldErrors.length > 0) {
      for (const field of failure.fieldErrors) {
        const control = this.form.get(field.field);
        control?.setErrors({ server: { key: fieldErrorKey(field.code), params: field.params } });
        control?.markAsTouched();
      }
      const first = failure.fieldErrors[0];
      this.failure.set({ key: fieldErrorKey(first.code), params: first.params });
    } else {
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    }
  }
}
