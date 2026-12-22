import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { EffectiveLightRule, LightRuleNode, LightRuleResponse, LightRulesResponse, OwnLightRule } from '@bba/api';
import { InvApi } from '@bba/api/inv';
import { type ApiError, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatInstant
} from '@bba/ui';
import { runFromTrigger } from '@bba/widgets';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { LightRuleDialog, type LightRuleDialogData } from './light-rule-dialog';
import { REASON_MAX, formatPercent } from './pricing-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; answer: LightRulesResponse };

const ROOT = 'root';

/**
 * "Semáforo de márgenes" of "Fijación de precios" (V231's tab; UC-INV-029, `stock_cost.read`): the company's rule (its own, else
 * 20 % / 30 %), every catalogue node in path order with its own rule and the rule in force for it and where it comes from
 * (BR-INV-027), and the latest changes. For `sale_price.update`: "Editar regla" on the company or a node (UC-INV-040) and, where a
 * rule of its own exists, "Usar regla superior" with a reason (UC-INV-043). After a change the rules are read again.
 */
@Component({
  selector: 'bba-margin-lights',
  imports: [
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'inventory.pricing.lights.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        @if (answer(); as rules) {
          <p class="text-secondary note">{{ 'inventory.pricing.lights.note' | translate }}</p>
          <bba-card [heading]="'inventory.pricing.lights.company' | translate" data-testid="light-root">
            <div class="root">
              <span class="bands" data-testid="light-root-bands">{{ bands(rules.rootEffective) }}</span>
              <bba-status-tag
                [tone]="rules.root ? 'accent' : 'neutral'"
                [label]="'inventory.pricing.lights.source.' + rules.rootEffective.source | translate"
              />
              @if (canSet) {
                <span class="actions">
                  <bba-button
                    variant="outlined"
                    size="sm"
                    icon="edit"
                    data-testid="edit-light-root"
                    [disabled]="editing.running()"
                    [label]="'inventory.pricing.lights.edit' | translate"
                    (clicked)="edit(null, rules.root ?? null, rules.rootEffective)"
                  />
                  @if (rules.root) {
                    <bba-button
                      variant="text"
                      size="sm"
                      icon="undo"
                      data-testid="clear-light-root"
                      [disabled]="editing.running()"
                      [label]="'inventory.pricing.lights.useDefault' | translate"
                      (clicked)="clear(null, rules.root)"
                    />
                  }
                </span>
              }
            </div>
          </bba-card>

          @if (rules.nodes.length === 0) {
            <bba-empty-state
              icon="account_tree"
              [title]="'inventory.pricing.lights.noNodesTitle' | translate"
              [body]="'inventory.pricing.lights.noNodesBody' | translate"
            />
          } @else {
            <bba-table data-testid="light-nodes" [label]="'inventory.pricing.lights.nodes' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.pricing.lights.node' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.lights.own' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.lights.effective' | translate }}</th>
                  @if (canSet) {
                    <th scope="col">
                      <span class="sr-only">{{ 'inventory.pricing.list.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (row of rules.nodes; track row.node.id) {
                  <tr [attr.data-path]="row.node.path">
                    <th scope="row">
                      <span class="node" [class.indent-2]="row.node.level === 2" [class.indent-3]="row.node.level === 3">
                        <span class="mono">{{ row.node.code }}</span>
                        {{ row.node.name }}
                        @if (!row.node.active) {
                          <bba-status-tag tone="neutral" [label]="'inventory.state.inactive' | translate" />
                        }
                      </span>
                    </th>
                    <td class="cell-nowrap" data-testid="light-own">{{ row.rule ? bands(row.rule) : '—' }}</td>
                    <td data-testid="light-effective">
                      {{ bands(row.effective) }}
                      <span class="text-caption text-secondary sub">{{ origin(row.effective, row.node.id) }}</span>
                    </td>
                    @if (canSet) {
                      <td>
                        <div class="row-actions">
                          <bba-button
                            variant="outlined"
                            size="sm"
                            icon="edit"
                            data-testid="edit-light-rule"
                            [disabled]="editing.running()"
                            [label]="'inventory.pricing.lights.edit' | translate"
                            (clicked)="edit(row.node, row.rule ?? null, row.effective)"
                          />
                          @if (row.rule) {
                            <bba-button
                              variant="text"
                              size="sm"
                              icon="undo"
                              data-testid="clear-light-rule"
                              [disabled]="editing.running()"
                              [label]="'inventory.pricing.lights.useParent' | translate"
                              (clicked)="clear(row.node, row.rule)"
                            />
                          }
                        </div>
                      </td>
                    }
                  </tr>
                }
              </tbody>
            </bba-table>
          }

          <h2 class="text-card-heading">{{ 'inventory.pricing.lights.history' | translate }}</h2>
          @if (rules.history.length === 0) {
            <p class="text-secondary note" data-testid="light-history-empty">{{ 'inventory.pricing.lights.historyEmpty' | translate }}</p>
          } @else {
            <bba-table data-testid="light-history" [label]="'inventory.pricing.lights.history' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'inventory.pricing.history.date' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.lights.node' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.history.before' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.history.after' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.history.user' | translate }}</th>
                  <th scope="col">{{ 'inventory.pricing.history.reason' | translate }}</th>
                </tr>
              </thead>
              <tbody>
                @for (change of rules.history; track change.id) {
                  <tr>
                    <td class="cell-nowrap">{{ instant(change.changedAt) }}</td>
                    <th scope="row">{{ change.node ? change.node.path : ('inventory.pricing.lights.company' | translate) }}</th>
                    <td class="cell-nowrap">{{ change.before ? bands(change.before) : '—' }}</td>
                    <td class="cell-nowrap">{{ change.after ? bands(change.after) : ('inventory.pricing.lights.cleared' | translate) }}</td>
                    <td>{{ change.changedBy.name }}</td>
                    <td>{{ change.reason }}</td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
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
    .note,
    h2 {
      margin: 0;
    }
    .root {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-4);
    }
    .bands {
      font-weight: var(--font-weight-semibold);
    }
    .actions,
    .row-actions {
      display: flex;
      flex-wrap: wrap;
      justify-content: flex-end;
      gap: var(--space-2);
      margin-inline-start: auto;
    }
    .node {
      display: inline-flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-1) var(--space-2);
    }
    .indent-2 {
      padding-inline-start: var(--space-4);
    }
    .indent-3 {
      padding-inline-start: var(--space-8);
    }
    .sub {
      display: block;
    }
  `
})
export class MarginLights implements OnInit {
  private readonly api = inject(InvApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  /** The rules' buttons wait while one is edited and the rules read again. */
  protected readonly editing = new ActionLock();
  private readonly translate = inject(TranslateService);
  private readonly session = inject(SessionStore);

  protected readonly canSet = this.session.can('sale_price.update');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly answer = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.answer : null;
  });
  /** Each node's path by id, to name where an inherited rule comes from. */
  private readonly paths = computed(() => new Map((this.answer()?.nodes ?? []).map((row) => [row.node.id, row.node.path])));

  ngOnInit(): void {
    void this.reload();
  }

  protected bands(rule: { startBp: number; endBp: number }): string {
    return this.translate.instant('inventory.pricing.lights.bands', {
      start: formatPercent(rule.startBp),
      end: formatPercent(rule.endBp)
    }) as string;
  }

  /** Where a rule in force comes from: the node's own, an ancestor (its path), the company, or the default. */
  protected origin(rule: EffectiveLightRule, nodeId: string): string {
    if (rule.source === 'NODE' && rule.nodeId === nodeId) return this.t('inventory.pricing.lights.source.NODE');
    if (rule.source === 'NODE') {
      return this.translate.instant('inventory.pricing.lights.fromNode', { path: this.paths().get(rule.nodeId ?? '') ?? '' }) as string;
    }
    return this.translate.instant(`inventory.pricing.lights.source.${rule.source}`) as string;
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  /** UC-INV-040: from the rule in force; the node's own version (0 when none) is the `If-Match`. */
  protected edit(node: LightRuleNode | null, own: OwnLightRule | null, effective: EffectiveLightRule): Promise<void> {
    return runFromTrigger(this.editing, async () => {
      const data: LightRuleDialogData = {
        id: node?.id ?? ROOT,
        scope: node ? `${node.path} ${node.name}` : this.t('inventory.pricing.lights.company'),
        startBp: effective.startBp,
        endBp: effective.endBp,
        version: own?.version ?? 0
      };
      const saved = await firstValueFrom(
        this.dialog
          .open<LightRuleDialog, LightRuleDialogData, LightRuleResponse>(LightRuleDialog, {
            ...dialogSize('sm'),
            data,
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (saved) this.toast.success('inventory.pricing.lights.saved');
      await this.reload();
    });
  }

  /** UC-INV-043: "Usar regla superior" (the company's: "Usar la regla predeterminada") with a reason, inside the confirmation. */
  protected async clear(node: LightRuleNode | null, own: OwnLightRule): Promise<void> {
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: node ? 'inventory.pricing.lights.clearTitle' : 'inventory.pricing.lights.clearRootTitle',
        message: node ? 'inventory.pricing.lights.clearMessage' : 'inventory.pricing.lights.clearRootMessage',
        params: { scope: node ? node.path : '' },
        confirmLabel: node ? 'inventory.pricing.lights.useParent' : 'inventory.pricing.lights.useDefault',
        icon: 'undo',
        reason: { label: 'inventory.pricing.dialog.reason', maxLength: REASON_MAX, singleLine: true },
        refresh: () => this.reload(),
        action: (reason) =>
          firstValueFrom(
            this.api.clearMarginLightRule({ path: { id: node?.id ?? ROOT }, header: { 'If-Match': `"${own.version}"` } }, { reason })
          )
      })
    );
    // After a success the confirmation has already read the rules again.
    if (done) this.toast.success('inventory.pricing.lights.clearedDone');
    else await this.reload();
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      this.load.set({ state: 'ready', answer: await firstValueFrom(this.api.listMarginLightRules()) });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private t(key: string): string {
    return this.translate.instant(key) as string;
  }
}
