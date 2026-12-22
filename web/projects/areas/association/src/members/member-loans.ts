import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import type { AssociationLoanListItem } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { OriginNav, SessionStore } from '@bba/core';
import { ButtonComponent, CardComponent, StatusTagComponent, TableComponent, formatMoney } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { toneOfStatus } from '../loans/request-rules';

const SHOWN = 20;

/**
 * "Préstamos y solicitudes" of a member's page (ASO-04): the member's loan requests, newest first, each row a link to the request,
 * for who may read loans (`association_loan.read`). "Nueva solicitud" opens the simulator and "Ver todas" the requests list filtered
 * by this member. A reader who may not read loans sees no card; a failed read leaves the card out, as the page does without it.
 */
@Component({
  selector: 'bba-member-loans',
  imports: [ButtonComponent, CardComponent, RouterLink, StatusTagComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (shown()) {
      <bba-card id="sec-loans" [heading]="'association.members.loans.title' | translate">
        @if (items().length === 0) {
          <p class="text-secondary" data-testid="member-loans-empty">{{ 'association.members.loans.empty' | translate }}</p>
        } @else {
          <bba-table data-testid="member-loans" [label]="'association.members.loans.title' | translate">
            <thead>
              <tr>
                <th scope="col">{{ 'association.requests.fields.folio' | translate }}</th>
                <th scope="col" class="hide-sm">{{ 'association.requests.fields.product' | translate }}</th>
                <th scope="col" class="num">{{ 'association.requests.fields.amount' | translate }}</th>
                <th scope="col">{{ 'association.requests.fields.status' | translate }}</th>
              </tr>
            </thead>
            <tbody>
              @for (loan of items(); track loan.id) {
                <tr [attr.data-folio]="loan.folio">
                  <th scope="row" class="cell-nowrap">
                    <a
                      class="link mono"
                      data-testid="member-loan-link"
                      [routerLink]="['/asociacion/solicitudes', loan.id]"
                      [state]="origin.from()"
                      >{{ loan.folio }}</a
                    >
                  </th>
                  <td class="hide-sm">{{ 'association.simulator.product.' + loan.product | translate }}</td>
                  <td class="num cell-nowrap">Q {{ money(loan.amount) }}</td>
                  <td>
                    <bba-status-tag [tone]="tone(loan.status)" [label]="'association.requests.status.' + loan.status | translate" />
                  </td>
                </tr>
              }
            </tbody>
          </bba-table>
        }
        <div class="actions">
          @if (session.can('association_loan.create')) {
            <bba-button
              variant="outlined"
              icon="add"
              data-testid="member-new-request"
              [label]="'association.members.loans.new' | translate"
              (clicked)="newRequest()"
            />
          }
          @if (items().length > 0) {
            <a
              class="link"
              data-testid="member-loans-all"
              routerLink="/asociacion/solicitudes"
              [queryParams]="{ socio: memberId() }"
              [state]="origin.from()"
              >{{ 'association.members.loans.all' | translate }}</a
            >
          }
        </div>
      </bba-card>
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    .actions {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
      margin-top: var(--space-3);
    }
    p {
      margin: 0;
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
export class MemberLoans {
  readonly memberId = input.required<string>();

  private readonly api = inject(AsoApi);
  protected readonly session = inject(SessionStore);
  protected readonly origin = inject(OriginNav);
  protected readonly items = signal<AssociationLoanListItem[]>([]);
  protected readonly shown = signal(false);

  constructor() {
    effect(() => {
      const id = this.memberId();
      untracked(() => void this.load(id));
    });
  }

  protected money(cents: number): string {
    return formatMoney(cents);
  }
  protected tone(status: string) {
    return toneOfStatus(status);
  }

  /** The simulator is where a request starts (UC-ASO-040); the member is chosen there. */
  protected newRequest(): void {
    void this.origin.open(`/asociacion/simulador?nueva=si&socio=${this.memberId()}`);
  }

  private async load(memberId: string): Promise<void> {
    if (!this.session.can('association_loan.read')) {
      this.shown.set(false);
      return;
    }
    try {
      const answer = await firstValueFrom(this.api.listAssociationLoans({ query: { memberId, sort: '-folio', page: 1, size: SHOWN } }));
      this.items.set(answer.items);
      this.shown.set(true);
    } catch {
      this.shown.set(false);
    }
  }
}
