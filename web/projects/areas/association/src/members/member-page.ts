import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router } from '@angular/router';
import type { InstructionListResponse, InstructionResponse, MemberResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ActionLock, type ApiError, OriginNav, SessionStore, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  ErrorStateComponent,
  type KeyValueItem,
  KeyValueComponent,
  KpiTileComponent,
  PageHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatDate,
  formatInstant,
  formatMoney
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BankDialog, type BankDialogData } from './bank-dialog';
import { InstructionDialog, type InstructionDialogData } from './instruction-dialog';
import { MemberDialog, type MemberDialogData } from './member-dialog';
import { SavingsCard } from '../savings/savings-card';
import { MemberLoans } from './member-loans';
import {
  BANK_STATE_TONE,
  INSTRUCTION_STATE_TONE,
  MEMBER_STATUS_TONE,
  type InstructionState,
  type MemberStatus,
  bankState,
  bpsToPercent,
  formatMonth
} from './member-rules';
import { runFromTrigger } from '../run-from-trigger';

type Load =
  { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; member: MemberResponse; history: InstructionResponse[] };

/**
 * A member's page (UC-ASO-004): the profile, the bank details with their verification (BR-ASO-004), and the payroll instruction with
 * V338's projection tiles (Ordinario, Extraordinario, Patronal aparte, Descuento fijo del socio; UC-ASO-009, UC-ASO-010). Actions
 * for who holds each permission: "Editar" (UC-ASO-006), "Datos bancarios" (UC-ASO-007), "Verificar" (UC-ASO-008, another person than
 * whoever set them) and "Nueva instrucción" (UC-ASO-009). The account number shows masked unless the person may read it whole. The
 * API decides; every change sends the version on screen as `If-Match`.
 */
@Component({
  selector: 'bba-member-page',
  imports: [
    PageHeaderComponent,
    ButtonComponent,
    CardComponent,
    KeyValueComponent,
    KpiTileComponent,
    MemberLoans,
    ReasonComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    TableComponent,
    SavingsCard,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'association.members.page.loading' | translate" />
      }
      @case ('error') {
        <bba-page-header [title]="'association.members.list.title' | translate" [back]="back" />
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (member(); as m) {
          <bba-page-header [title]="m.name" [subtitle]="m.number" [back]="back">
            <div meta>
              <bba-status-tag
                data-testid="member-status"
                [tone]="statusTone(m.status)"
                [label]="'association.members.status.' + m.status | translate"
              />
              <bba-status-tag
                data-testid="member-bank-state"
                [tone]="bankTone()"
                [label]="'association.members.bankState.' + bank() | translate"
              />
            </div>
            <div actions>
              <bba-button
                variant="outlined"
                icon="description"
                data-testid="member-statement"
                [label]="'association.members.page.statement' | translate"
                (clicked)="statement()"
              />
              @if (session.can('association_member.update')) {
                <bba-button
                  variant="outlined"
                  icon="edit"
                  data-testid="edit-member"
                  [label]="'association.members.page.edit' | translate"
                  [disabled]="dialogLock.running()"
                  (clicked)="edit()"
                />
              }
            </div>
          </bba-page-header>

          <div class="sections">
            <bba-card [heading]="'association.members.page.profile' | translate">
              <bba-key-value data-testid="profile" [items]="profile()" />
            </bba-card>
            <bba-card [heading]="'association.members.page.bank' | translate">
              <bba-key-value data-testid="bank" [items]="bankItems()" />
              <div class="actions">
                @if (session.can('association_member.update')) {
                  <bba-button
                    variant="outlined"
                    icon="edit"
                    data-testid="edit-bank"
                    [label]="'association.members.page.editBank' | translate"
                    [disabled]="dialogLock.running()"
                    (clicked)="editBank()"
                  />
                }
                @if (session.can('association_member.verify') && bank() === 'POR_VERIFICAR') {
                  <bba-button
                    variant="filled"
                    icon="verified"
                    data-testid="verify-bank"
                    [label]="'association.members.page.verify' | translate"
                    [disabled]="settByMe() || dialogLock.running()"
                    (clicked)="verify()"
                  />
                }
              </div>
              @if (session.can('association_member.verify') && bank() === 'POR_VERIFICAR' && settByMe()) {
                <bba-reason data-testid="verify-barred" text="association.members.page.barred" />
              }
            </bba-card>
          </div>

          <bba-card [heading]="'association.instruction.title' | translate">
            @if (m.instruction; as latest) {
              <div class="tiles" data-testid="projection">
                <bba-kpi-tile
                  data-testid="tile-ordinary"
                  [label]="'association.instruction.tiles.ordinary' | translate"
                  [value]="money(latest.ordinary)"
                  [caption]="percent(latest.ordinaryBps)"
                />
                <bba-kpi-tile
                  data-testid="tile-extraordinary"
                  [label]="'association.instruction.tiles.extraordinary' | translate"
                  [value]="money(latest.extraordinary)"
                  [caption]="extraCaption(latest)"
                />
                <bba-kpi-tile
                  data-testid="tile-employer"
                  [label]="'association.instruction.tiles.employer' | translate"
                  [value]="money(latest.employerContribution)"
                  [caption]="'association.instruction.tiles.employerNote' | translate"
                />
                <bba-kpi-tile
                  data-testid="tile-deduction"
                  [label]="'association.instruction.tiles.deduction' | translate"
                  [value]="money(latest.deduction)"
                  [caption]="'association.instruction.tiles.deductionNote' | translate"
                />
              </div>
              <p class="text-secondary since" data-testid="instruction-since">
                {{
                  'association.instruction.since'
                    | translate
                      : { month: month(latest.effectiveMonth), state: ('association.instruction.state.' + latest.state | translate) }
                }}
              </p>
            } @else {
              <p class="text-secondary" data-testid="no-instruction">{{ 'association.instruction.none' | translate }}</p>
            }
            @if (session.can('association_member.update')) {
              <div class="actions">
                <bba-button
                  variant="outlined"
                  icon="add"
                  data-testid="new-instruction"
                  [label]="'association.instruction.new' | translate"
                  [disabled]="m.status !== 'ACTIVO' || dialogLock.running()"
                  (clicked)="newInstruction()"
                />
              </div>
              @if (m.status !== 'ACTIVO') {
                <bba-reason data-testid="instruction-reason" text="association.instruction.needsActive" />
              }
            }
            @if (history().length > 0) {
              <bba-table data-testid="instruction-history" [label]="'association.instruction.history' | translate">
                <thead>
                  <tr>
                    <th scope="col">{{ 'association.instruction.columns.month' | translate }}</th>
                    <th scope="col">{{ 'association.instruction.columns.state' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.instruction.fields.baseSalary' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.instruction.tiles.ordinary' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.instruction.tiles.extraordinary' | translate }}</th>
                    <th scope="col" class="num">{{ 'association.instruction.tiles.deduction' | translate }}</th>
                  </tr>
                </thead>
                <tbody>
                  @for (row of history(); track row.id) {
                    <tr>
                      <th scope="row" class="cell-nowrap">{{ month(row.effectiveMonth) }}</th>
                      <td>
                        <bba-status-tag
                          [tone]="instructionTone(row.state)"
                          [label]="'association.instruction.state.' + row.state | translate"
                        />
                      </td>
                      <td class="num">{{ money(row.baseSalary) }}</td>
                      <td class="num">{{ money(row.ordinary) }}</td>
                      <td class="num">{{ money(row.extraordinary) }}</td>
                      <td class="num">{{ money(row.deduction) }}</td>
                    </tr>
                  }
                </tbody>
              </bba-table>
            }
          </bba-card>

          <bba-member-loans [memberId]="m.id" />

          <bba-savings-card [member]="m" />
        }
      }
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .actions {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin-top: var(--space-3);
    }
    .since {
      margin: var(--space-2) 0 0;
    }
    .sections {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 22rem), 1fr));
      gap: var(--space-4);
    }
    .tiles {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 12rem), 1fr));
      gap: var(--space-3);
    }
    .num {
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
  `
})
export class MemberPage {
  readonly id = input.required<string>();

  private readonly api = inject(AsoApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  protected readonly origin = inject(OriginNav);
  /** "Volver a <the list or request the member was opened from>", else the members' list (UX-2). */
  protected readonly back = this.origin.back({
    url: '/asociacion/socios',
    label: this.translate.instant('association.members.list.title') as string
  });
  protected readonly session = inject(SessionStore);
  /** From the press of a button that opens a dialog until the page is read again (GEN-10). */
  protected readonly dialogLock = new ActionLock();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly member = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.member : null;
  });
  protected readonly history = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.history : [];
  });
  private readonly me = computed(() => this.session.me()?.user.id ?? null);
  protected readonly bank = computed(() => bankState(this.member()?.bank));
  protected readonly bankTone = computed(() => BANK_STATE_TONE[this.bank()]);
  /** Whoever set the details does not verify them (BR-ASO-004); the server decides, the button says why it is off. */
  protected readonly settByMe = computed(() => {
    const setBy = this.member()?.bank?.setBy;
    return !!setBy && setBy === this.me();
  });

  protected readonly profile = computed<KeyValueItem[]>(() => {
    const m = this.member();
    if (!m) return [];
    return [
      { label: this.t('fields.number'), value: m.number, mono: true },
      { label: this.t('fields.employerCode'), value: m.employerCode, mono: true },
      { label: this.t('fields.legacyCode'), value: m.legacyCode ?? null, mono: !!m.legacyCode },
      { label: this.t('fields.position'), value: m.position ?? null },
      { label: this.t('fields.area'), value: m.area ?? null },
      { label: this.t('fields.workEmail'), value: m.workEmail ?? null },
      { label: this.t('fields.phone'), value: m.phone ?? null },
      { label: this.t('fields.address'), value: m.address ?? null },
      { label: this.t('fields.hiredOn'), value: m.hiredOn ? formatDate(m.hiredOn) : null },
      { label: this.t('fields.affiliatedOn'), value: m.affiliatedOn ? formatDate(m.affiliatedOn) : null },
      { label: this.t('fields.leftOn'), value: m.leftOn ? formatDate(m.leftOn) : null }
    ];
  });

  protected readonly bankItems = computed<KeyValueItem[]>(() => {
    const m = this.member();
    const bank = m?.bank;
    if (!m || !bank) {
      return [
        {
          label: this.t('page.bankDetails'),
          value: null,
          tag: { tone: this.bankTone(), label: this.t('bankState.NONE'), testId: 'bank-state' }
        }
      ];
    }
    const byMe = (who: string | null | undefined) => (who && who === this.me() ? ` ${this.t('page.byYou')}` : '');
    const when = (instant: string | null | undefined) => (instant ? formatInstant(instant) : '—');
    return [
      { label: this.t('bank.bank'), value: bank.bankName },
      { label: this.t('bank.accountType'), value: this.t(`bank.type.${bank.accountType}`) },
      { label: this.t('bank.accountNumber'), value: bank.accountNumber, mono: true },
      { label: this.t('page.setAt'), value: `${when(bank.setAt)}${byMe(bank.setBy)}` },
      {
        label: this.t('page.verification'),
        value: bank.verified ? `${when(bank.verifiedAt)}${byMe(bank.verifiedBy)}` : this.t('page.waitsVerification'),
        tag: { tone: this.bankTone(), label: this.t(`bankState.${this.bank()}`), testId: 'bank-state' }
      }
    ];
  });

  constructor() {
    effect(() => {
      this.id();
      untracked(() => void this.reload());
    });
  }

  protected statusTone(status: string) {
    return MEMBER_STATUS_TONE[status as MemberStatus] ?? 'neutral';
  }

  protected instructionTone(state: string) {
    return INSTRUCTION_STATE_TONE[state as InstructionState] ?? 'neutral';
  }

  protected money(cents: number): string {
    return `Q ${formatMoney(cents)}`;
  }

  protected percent(bps: number): string {
    return `${bpsToPercent(bps)} %`;
  }

  protected month(month: string): string {
    return formatMonth(month);
  }

  protected extraCaption(instruction: InstructionResponse): string {
    if (instruction.extraMode === 'PORCENTAJE' && instruction.extraBps != null) return this.percent(instruction.extraBps);
    return this.translate.instant(`association.instruction.mode.${instruction.extraMode}`) as string;
  }

  /** UC-ASO-083: the member's statement as at today (the date is chosen there). */
  protected statement(): void {
    void this.origin.open(`/asociacion/estado-de-cuenta/${this.id()}`);
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const [member, history]: [MemberResponse, InstructionListResponse] = await Promise.all([
        firstValueFrom(this.api.getAssociationMember({ path: { id: this.id() } })),
        firstValueFrom(this.api.listAssociationInstructions({ path: { id: this.id() } }))
      ]);
      this.load.set({ state: 'ready', member, history: history.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** UC-ASO-006. */
  protected async edit(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<MemberDialog, MemberDialogData, MemberResponse>(MemberDialog, {
            ...dialogSize('md'),
            data: { member: this.member()! },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('association.members.dialog.saved');
      // A refused save may have reloaded the member inside the dialog (412): the page shows what is stored now.
      await this.reload();
    });
  }

  /** UC-ASO-007. */
  protected async editBank(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<BankDialog, BankDialogData, MemberResponse>(BankDialog, {
            ...dialogSize('sm'),
            data: { member: this.member()! },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('association.members.bank.saved');
      await this.reload();
    });
  }

  /** UC-ASO-008: another person than whoever set the details (BR-ASO-004). */
  protected async verify(): Promise<void> {
    const m = this.member()!;
    const bank = m.bank!;
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'association.members.page.confirmVerify.title',
        message: 'association.members.page.confirmVerify.message',
        params: { name: m.name, bank: bank.bankName, account: bank.accountNumber },
        confirmLabel: 'association.members.page.confirmVerify.confirm',
        icon: 'verified',
        refresh: () => this.reload(),
        action: () => firstValueFrom(this.api.verifyAssociationMemberBank({ path: { id: m.id }, header: { 'If-Match': `"${m.version}"` } }))
      })
    );
    if (done) this.toast.success('association.members.page.verified');
    else await this.reload();
  }

  /** UC-ASO-009. */
  protected async newInstruction(): Promise<void> {
    await runFromTrigger(this.dialogLock, async () => {
      const saved = await firstValueFrom(
        this.dialog
          .open<InstructionDialog, InstructionDialogData, InstructionResponse>(InstructionDialog, {
            ...dialogSize('md'),
            data: { member: this.member()! },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('association.instruction.saved');
      await this.reload();
    });
  }

  private t(key: string, params?: Record<string, unknown>): string {
    return this.translate.instant(`association.members.${key}`, params) as string;
  }
}
