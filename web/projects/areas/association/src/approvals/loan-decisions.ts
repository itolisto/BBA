import { Injectable, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { AssociationLoanResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { ConfirmDialogService, dialogSize } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import { CreditApproveDialog, type CreditApproveDialogData } from './credit-approve-dialog';
import { ReleaseSignDialog, type ReleaseSignDialogData } from './release-sign-dialog';

/** What a decision dialog answers: the loan as saved, `conflict` (a `412`: reload and review) or nothing (cancelled). */
export type DecisionResult = AssociationLoanResponse | 'conflict' | undefined;

/** The loan a rejection names: its id and the version the screen read (`If-Match`). */
export interface DecidedLoan {
  readonly id: string;
  readonly version: number;
  readonly folio: string;
}

/** The longest reason a rejection keeps (UC-ASO-046, UC-ASO-051). */
export const REJECT_REASON_MAX = 500;

/**
 * The four decisions of the credit workflow, shared by "Autorizaciones de crédito" and the loan's page so one screen and the other
 * ask the same questions and show the server's refusals the same way: approve a credit (UC-ASO-045), reject it (UC-ASO-046), sign
 * the release for a seat (UC-ASO-050) and reject it (UC-ASO-051). Every write sends the version the screen read as `If-Match`; who
 * may decide, and who the engine bars, is the server's answer.
 */
@Injectable({ providedIn: 'root' })
export class LoanDecisions {
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly api = inject(AsoApi);

  approve(data: CreditApproveDialogData): Promise<DecisionResult> {
    return firstValueFrom(
      this.dialog
        .open<CreditApproveDialog, CreditApproveDialogData, AssociationLoanResponse | 'conflict'>(CreditApproveDialog, {
          ...dialogSize('md'),
          data,
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
  }

  sign(data: ReleaseSignDialogData): Promise<DecisionResult> {
    return firstValueFrom(
      this.dialog
        .open<ReleaseSignDialog, ReleaseSignDialogData, AssociationLoanResponse | 'conflict'>(ReleaseSignDialog, {
          ...dialogSize('sm'),
          data,
          autoFocus: 'first-tabbable'
        })
        .afterClosed()
    );
  }

  /** The credit's rejection with its reason; answers whether it was made, after the screen's `refresh`. A refusal stays in the dialog. */
  rejectCredit(loan: DecidedLoan, refresh: () => Promise<unknown>): Promise<boolean> {
    return firstValueFrom(
      this.confirm.confirm({
        title: 'association.approvals.rejectCredit.title',
        message: 'association.approvals.rejectCredit.message',
        params: { folio: loan.folio },
        tone: 'warn',
        confirmLabel: 'association.approvals.reject',
        icon: 'block',
        reason: { label: 'association.approvals.reason', maxLength: REJECT_REASON_MAX },
        refresh,
        action: (reason) =>
          firstValueFrom(
            this.api.rejectAssociationLoanCredit({ path: { id: loan.id }, header: { 'If-Match': `"${loan.version}"` } }, { reason })
          )
      })
    );
  }

  /** The release's rejection with its reason (a signer's rejection ends the loan, BR-ASO-020); answers whether it was made. */
  rejectRelease(loan: DecidedLoan, refresh: () => Promise<unknown>): Promise<boolean> {
    return firstValueFrom(
      this.confirm.confirm({
        title: 'association.approvals.rejectRelease.title',
        message: 'association.approvals.rejectRelease.message',
        warning: 'association.approvals.rejectRelease.warning',
        params: { folio: loan.folio },
        tone: 'warn',
        confirmLabel: 'association.approvals.reject',
        icon: 'block',
        reason: { label: 'association.approvals.reason', maxLength: REJECT_REASON_MAX },
        refresh,
        action: (reason) =>
          firstValueFrom(
            this.api.rejectAssociationLoanRelease({ path: { id: loan.id }, header: { 'If-Match': `"${loan.version}"` } }, { reason })
          )
      })
    );
  }
}
