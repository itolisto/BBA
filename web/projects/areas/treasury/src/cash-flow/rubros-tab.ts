import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { CashFlowRubroResponse } from '@bba/api';
import { ActionLock, SessionStore } from '@bba/core';
import { ButtonComponent, EmptyStateComponent, StatusTagComponent, TableComponent, ToastService, dialogSize, formatCount } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { RubroDialog, type RubroDialogData } from './rubro-dialog';
import { runFromTrigger } from '../run-from-trigger';

/**
 * The catalogue of rubros (UC-TRE-026), in the order the API gives it (activity, then code): code, name, activity, how many accounts
 * name it and whether it is active. Whoever holds `cash_flow_map.update` adds one (UC-TRE-028) and changes one (UC-TRE-029); an
 * inactive rubro takes no new account and keeps those it has (BR-TRE-017). The page holds the list; this tab reports a save.
 */
@Component({
  selector: 'bba-rubros-tab',
  imports: [ButtonComponent, EmptyStateComponent, StatusTagComponent, TableComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="bar">
      <p class="text-secondary count" data-testid="rubro-count">
        {{ 'treasury.flow.rubros.count' | translate: { count: formatCount(rubros().length) } }}
      </p>
      @if (canEdit()) {
        <bba-button
          variant="filled"
          icon="add"
          data-testid="new-rubro"
          [label]="'treasury.flow.rubros.new' | translate"
          [disabled]="acting.running()"
          (clicked)="edit(null)"
        />
      }
    </div>
    @if (rubros().length === 0) {
      <bba-empty-state
        icon="account_tree"
        [title]="'treasury.flow.rubros.emptyTitle' | translate"
        [body]="(canEdit() ? 'treasury.flow.rubros.emptyBody' : 'treasury.flow.rubros.emptyBodyReader') | translate"
      />
    } @else {
      <bba-table data-testid="rubros" [label]="'treasury.flow.rubros.title' | translate">
        <thead>
          <tr>
            @if (showCode()) {
              <th scope="col">{{ 'treasury.flow.fields.code' | translate }}</th>
            }
            <th scope="col">{{ 'treasury.flow.fields.name' | translate }}</th>
            <th scope="col">{{ 'treasury.flow.fields.activity' | translate }}</th>
            <th scope="col" class="num">{{ 'treasury.flow.fields.accounts' | translate }}</th>
            <th scope="col">{{ 'treasury.flow.fields.state' | translate }}</th>
            @if (canEdit()) {
              <th scope="col" class="actions">
                <span class="sr-only">{{ 'treasury.flow.rubros.actions' | translate }}</span>
              </th>
            }
          </tr>
        </thead>
        <tbody>
          @for (rubro of rubros(); track rubro.id) {
            <tr [attr.data-code]="rubro.code">
              @if (showCode()) {
                <th scope="row" class="mono">{{ rubro.code }}</th>
                <td>{{ rubro.name }}</td>
              } @else {
                <th scope="row">{{ rubro.name }}</th>
              }
              <td>{{ 'treasury.flow.activity.' + rubro.activity | translate }}</td>
              <td class="num" data-testid="rubro-accounts">{{ formatCount(rubro.mappedAccounts) }}</td>
              <td>
                <bba-status-tag
                  [tone]="rubro.active ? 'success' : 'neutral'"
                  [label]="(rubro.active ? 'treasury.flow.state.active' : 'treasury.flow.state.inactive') | translate"
                />
              </td>
              @if (canEdit()) {
                <td class="actions">
                  <bba-button
                    variant="text"
                    size="sm"
                    icon="edit"
                    data-testid="edit-rubro"
                    [label]="'treasury.flow.rubros.edit' | translate"
                    [disabled]="acting.running()"
                    (clicked)="edit(rubro)"
                  />
                </td>
              }
            </tr>
          }
        </tbody>
      </bba-table>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .count {
      margin: 0;
    }
    .actions {
      text-align: end;
      white-space: nowrap;
    }
  `
})
export class RubrosTab {
  readonly rubros = input.required<readonly CashFlowRubroResponse[]>();
  /** The page's read of the catalogue, awaited after a rubro was created or changed (GEN-10). */
  readonly reload = input.required<() => Promise<unknown>>();

  private readonly dialog = inject(MatDialog);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionStore);
  protected readonly canEdit = computed(() => this.session.can('cash_flow_map.update'));
  /** UX-6: the code is a technical name; its column is for who administers or audits (as the configuration pages' "Código" columns). */
  protected readonly showCode = computed(() => this.session.can('profile.read') || this.session.can('audit.read'));
  protected readonly acting = new ActionLock();
  protected formatCount = formatCount;

  protected edit(rubro: CashFlowRubroResponse | null): Promise<void> {
    return runFromTrigger(this.acting, async () => {
      const data: RubroDialogData = { rubro };
      const saved = await firstValueFrom(
        this.dialog.open<RubroDialog, RubroDialogData, CashFlowRubroResponse>(RubroDialog, { ...dialogSize('md'), data }).afterClosed()
      );
      if (!saved) return;
      this.toast.success(rubro ? 'treasury.flow.rubros.changed' : 'treasury.flow.rubros.created');
      await this.reload()();
    });
  }
}
