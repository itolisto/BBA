import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { Router, RouterLink } from '@angular/router';
import type { EmployeeAdvanceResponse } from '@bba/api';
import { SessionStore } from '@bba/core';
import { ButtonComponent, CardComponent, EmptyStateComponent, PageHeaderComponent, ToastService, dialogSize } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { EmployeeAdvanceDialog } from './employee-advance-dialog';

/**
 * "Anticipos a empleados" (UC-PAY-047): where an employee's advance is recorded. The API serves no list of employee advances (they
 * are kept apart from the suppliers' on "Anticipos"), so this page records one with "Nuevo anticipo a empleado" and opens its page,
 * from which it is paid (UC-PAY-060) and settled (UC-PAY-043); the reports that settle them are on "Liquidaciones de gastos".
 */
@Component({
  selector: 'bba-employee-advances-page',
  imports: [RouterLink, PageHeaderComponent, ButtonComponent, CardComponent, EmptyStateComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'purchasing.employeeAdvances.title' | translate" [subtitle]="'purchasing.employeeAdvances.subtitle' | translate">
      <div actions>
        @if (canCreate) {
          <bba-button
            variant="filled"
            icon="add"
            data-testid="new-employee-advance"
            [label]="'purchasing.employeeAdvances.new' | translate"
            (clicked)="create()"
          />
        }
      </div>
    </bba-page-header>

    <bba-card [heading]="'purchasing.employeeAdvances.howTitle' | translate">
      <p class="how" data-testid="employee-advances-how">{{ 'purchasing.employeeAdvances.how' | translate }}</p>
      <a class="link" data-testid="to-expense-reports" [routerLink]="['/compras/liquidaciones']">{{ 'purchasing.employeeAdvances.toReports' | translate }}</a>
    </bba-card>

    @if (!canCreate) {
      <bba-empty-state icon="savings" [title]="'purchasing.employeeAdvances.readerTitle' | translate" [body]="'purchasing.employeeAdvances.readerBody' | translate" />
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .how {
      margin: 0 0 var(--space-3);
    }
    .link {
      color: var(--text-primary);
      font-weight: var(--font-weight-semibold);
    }
  `
})
export class EmployeeAdvancesPage {
  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly router = inject(Router);
  private readonly session = inject(SessionStore);

  protected readonly canCreate = this.session.can('advance.create');

  /** UC-PAY-047: the dialog records the advance and its page opens. */
  protected async create(): Promise<void> {
    const saved = await firstValueFrom(
      this.dialog
        .open<EmployeeAdvanceDialog, unknown, EmployeeAdvanceResponse>(EmployeeAdvanceDialog, { ...dialogSize('md'), autoFocus: 'first-tabbable' })
        .afterClosed()
    );
    if (!saved) return;
    this.toast.success('purchasing.employeeAdvanceDialog.done', { number: saved.number });
    void this.router.navigate(['/compras/anticipos-empleados', saved.id]);
  }
}
