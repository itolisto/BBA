import { Injectable, inject } from '@angular/core';
import { SessionStore } from '@bba/core';
import { ConfirmDialogService, ToastService, formatDate, formatMoney } from '@bba/ui';
import { reconciledVoidLink, reconciledVoidParams } from '@bba/widgets';
import { TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { BenefitApi } from './benefits-api';
import type { BenefitApplication, BenefitOpening } from './benefits-models';
import { BENEFIT_LIMITS, benefitErrorParams } from './benefits-rules';

/**
 * The decisions on an opening and on an application, shared by the file's tab "Prestaciones" and by "Autorizaciones" (UC-PRL-062,
 * UC-PRL-063, UC-PRL-069, UC-PRL-070, UC-PRL-072): each asks a confirmation (a rejection and a void, their reason) and answers whether
 * it was done. The confirmation waits for the screen's `refresh`, so the screen does not read again (GEN-10). The API decides who may (BR-PRL-048, BR-PRL-050, BR-APR-007); a refusal shows inside the
 * confirmation. Each call sends the version the screen holds as `If-Match`.
 */
@Injectable({ providedIn: 'root' })
export class BenefitActions {
  private readonly api = inject(BenefitApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  /** UC-PRL-062: an opening counts in the balance from then on. */
  async approveOpening(opening: BenefitOpening, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.benefits.openingApprove.title',
        message: 'payroll.benefits.openingApprove.message',
        params: this.openingParams(opening),
        confirmLabel: 'payroll.benefits.approve',
        icon: 'task_alt',
        errorParams: benefitErrorParams,
        refresh,
        action: () => this.api.approveOpening(opening.id, opening.version)
      })
    );
    if (done) this.toast.success('payroll.benefits.done.openingApproved');
    return done;
  }

  /** UC-PRL-063: a rejected opening frees its cycle; the reason is one line of up to 500 characters. */
  async rejectOpening(opening: BenefitOpening, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.benefits.openingReject.title',
        message: 'payroll.benefits.openingReject.message',
        params: this.openingParams(opening),
        tone: 'warn',
        confirmLabel: 'payroll.benefits.reject',
        icon: 'close',
        reason: { label: 'payroll.benefits.reason', maxLength: BENEFIT_LIMITS.reason, singleLine: true },
        errorParams: benefitErrorParams,
        refresh,
        action: (reason) => this.api.rejectOpening(opening.id, opening.version, reason.trim())
      })
    );
    if (done) this.toast.success('payroll.benefits.done.openingRejected');
    return done;
  }

  /** UC-PRL-069: the balance is checked again; a refusal says what is available now. */
  async approveApplication(application: BenefitApplication, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.benefits.applicationApprove.title',
        message: 'payroll.benefits.applicationApprove.message',
        params: this.applicationParams(application),
        confirmLabel: 'payroll.benefits.approve',
        icon: 'task_alt',
        errorParams: benefitErrorParams,
        refresh,
        action: () => this.api.approveApplication(application.id, application.version)
      })
    );
    if (done) this.toast.success('payroll.benefits.done.applicationApproved');
    return done;
  }

  /** UC-PRL-070: only a pending application is rejected. */
  async rejectApplication(application: BenefitApplication, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.benefits.applicationReject.title',
        message: 'payroll.benefits.applicationReject.message',
        params: this.applicationParams(application),
        tone: 'warn',
        confirmLabel: 'payroll.benefits.reject',
        icon: 'close',
        reason: { label: 'payroll.benefits.reason', maxLength: BENEFIT_LIMITS.reason, singleLine: true },
        errorParams: benefitErrorParams,
        refresh,
        action: (reason) => this.api.rejectApplication(application.id, application.version, reason.trim())
      })
    );
    if (done) this.toast.success('payroll.benefits.done.applicationRejected');
    return done;
  }

  /** UC-PRL-072: the payment's entry is reversed; refused once a 20h run nets it, or while the entry is reconciled. */
  async voidApplication(application: BenefitApplication, refresh: () => Promise<unknown>): Promise<boolean> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'payroll.benefits.void.title',
        message: 'payroll.benefits.void.message',
        warning: 'payroll.benefits.void.warning',
        params: this.applicationParams(application),
        tone: 'warn',
        confirmLabel: 'payroll.benefits.void.confirm',
        icon: 'undo',
        reason: { label: 'payroll.benefits.reason', maxLength: BENEFIT_LIMITS.reason, singleLine: true },
        errorParams: (error) => benefitErrorParams({ params: reconciledVoidParams(error) }),
        errorLink: reconciledVoidLink(this.session.can('bank.read')),
        refresh,
        action: (reason) => this.api.voidApplication(application.id, application.version, reason.trim())
      })
    );
    if (done) this.toast.success('payroll.benefits.done.voided');
    return done;
  }

  private openingParams(opening: BenefitOpening): Record<string, unknown> {
    return {
      employee: opening.employee.code,
      benefit: this.translate.instant(`payroll.benefits.kind.${opening.benefit}`),
      cycle: formatDate(opening.cycleStart),
      amount: formatMoney(opening.amount)
    };
  }

  private applicationParams(application: BenefitApplication): Record<string, unknown> {
    return {
      employee: application.employee.code,
      benefit: this.translate.instant(`payroll.benefits.kind.${application.benefit}`),
      date: formatDate(application.date),
      amount: formatMoney(application.amount)
    };
  }
}
