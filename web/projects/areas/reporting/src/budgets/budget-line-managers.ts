import { NgTemplateOutlet } from '@angular/common';
import { toSignal } from '@angular/core/rxjs-interop';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormControl } from '@angular/forms';
import type { BudgetLineManagerResponse } from '@bba/api';
import { AuthApi } from '@bba/api/auth';
import { RepApi } from '@bba/api/rep';
import { type ApiError, SessionStore, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  CheckboxComponent,
  ErrorStateComponent,
  SpinnerComponent,
  SwitchComponent,
  TableComponent,
  ToastService
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; lines: BudgetLineManagerResponse[] };

interface Person {
  readonly id: string;
  readonly name: string;
  /** Whether the user's profile grants the permission to prepare segments; null when it cannot be known (no `profile.read`). */
  readonly eligible: boolean | null;
}

/** The permission a line manager needs to prepare the segments of the line's cells (BR-REP-030). */
const PREPARE = 'budget_segment.prepare';

const PAGE = 200;

/**
 * "Gerentes de línea" (UC-REP-031, UC-REP-047; V270 N-25), a card of "Control presupuestario": each business line with the people who
 * manage it, who prepare the segments of its cells (BR-REP-030). Whoever holds `budget.configure` edits one line's whole set of
 * managers from the company's active users (read with `user.read`); the others read.
 */
@Component({
  selector: 'bba-budget-line-managers',
  imports: [
    NgTemplateOutlet,
    CardComponent,
    TableComponent,
    ButtonComponent,
    CheckboxComponent,
    SpinnerComponent,
    SwitchComponent,
    ErrorStateComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card [heading]="'reporting.managers.heading' | translate">
      <p class="text-secondary">{{ 'reporting.managers.meaning' | translate }}</p>
      <ng-template #editor let-line>
        <form class="edit no-print" data-testid="managers-form" (submit)="$event.preventDefault(); save()">
          <h3 class="edit-title">
            {{ 'reporting.managers.editing' | translate: { code: line.businessLine.code, name: line.businessLine.name } }}
          </h3>
          @if (people() === null) {
            <bba-spinner [label]="'reporting.managers.loadingUsers' | translate" />
          } @else if (people()!.length === 0) {
            <p class="text-secondary" data-testid="no-users">{{ 'reporting.managers.noUsers' | translate }}</p>
          } @else {
            <!-- GAP-LED-03: only the users whose profile prepares segments, unless "Ver todos"; the others stay greyed with the reason. -->
            @if (hasIneligible()) {
              <bba-switch data-testid="show-all-users" [label]="'reporting.managers.showAll' | translate" [control]="showAll" />
            }
            <div class="people" role="group" [attr.aria-label]="'reporting.managers.managers' | translate">
              @for (person of shownPeople(); track person.id) {
                <bba-checkbox
                  data-testid="manager-option"
                  [attr.data-user]="person.name"
                  [label]="person.eligible === false ? person.name + ' · ' + ('reporting.managers.notEligible' | translate) : person.name"
                  [checked]="picked().has(person.id)"
                  [disabled]="person.eligible === false && !picked().has(person.id)"
                  (checkedChange)="toggle(person.id, $event)"
                />
              }
            </div>
          }
          @if (failure(); as failed) {
            <div class="form-error" role="alert" data-testid="form-error">{{ failed.key | translate: failed.params }}</div>
          }
          <div class="buttons">
            <bba-button
              type="submit"
              variant="filled"
              data-testid="save-managers"
              [label]="'reporting.managers.save' | translate"
              [loading]="saving()"
              [disabled]="people() === null"
            />
            <bba-button variant="text" [label]="'reporting.managers.cancel' | translate" (clicked)="cancel()" />
          </div>
        </form>
      </ng-template>
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'reporting.managers.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (lines().length === 0) {
            <p class="text-secondary" data-testid="no-lines">{{ 'reporting.managers.noLines' | translate }}</p>
          } @else {
            <bba-table [stickyFirstColumn]="true" data-testid="line-managers" [label]="'reporting.managers.heading' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'reporting.budgetPage.businessLine' | translate }}</th>
                  <th scope="col">{{ 'reporting.managers.managers' | translate }}</th>
                  @if (canConfigure) {
                    <th scope="col">
                      <span class="sr-only">{{ 'reporting.managers.actions' | translate }}</span>
                    </th>
                  }
                </tr>
              </thead>
              <tbody>
                @for (line of lines(); track line.businessLine.id) {
                  <tr data-testid="line-manager-row" [attr.data-business-line]="line.businessLine.code">
                    <th scope="row">
                      <span class="mono">{{ line.businessLine.code }}</span> {{ line.businessLine.name }}
                    </th>
                    <td data-testid="line-manager-names">
                      {{ names(line) || ('reporting.managers.none' | translate) }}
                    </td>
                    @if (canConfigure) {
                      <td class="actions">
                        <bba-button
                          variant="text"
                          size="sm"
                          data-testid="edit-managers"
                          [disabled]="saving()"
                          [label]="'reporting.managers.edit' | translate"
                          [ariaLabel]="'reporting.managers.editLine' | translate: { code: line.businessLine.code }"
                          (clicked)="edit(line)"
                        />
                      </td>
                    }
                  </tr>
                  @if (editing()?.businessLine?.id === line.businessLine.id) {
                    <!-- GAP-LED-03: the editor opens under its own row, not below the whole table. -->
                    <tr class="editor-row" data-testid="managers-editor">
                      <td [attr.colspan]="canConfigure ? 3 : 2">
                        <ng-container [ngTemplateOutlet]="editor" [ngTemplateOutletContext]="{ $implicit: line }" />
                      </td>
                    </tr>
                  }
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </bba-card>
  `,
  styles: `
    .actions {
      text-align: right;
    }
    .edit {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
      margin-top: var(--space-4);
    }
    .edit-title {
      margin: 0;
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .people {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(18rem, 100%), 1fr));
      gap: var(--space-1) var(--space-4);
    }
    .buttons {
      display: flex;
      gap: var(--space-2);
    }
  `
})
export class BudgetLineManagers {
  private readonly api = inject(RepApi);
  private readonly auth = inject(AuthApi);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionStore);

  protected readonly canConfigure = this.session.can('budget.configure');
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly editing = signal<BudgetLineManagerResponse | null>(null);
  protected readonly picked = signal<ReadonlySet<string>>(new Set());
  protected readonly people = signal<Person[] | null>(null);
  protected readonly saving = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  protected readonly showAll = new FormControl(false, { nonNullable: true });
  private readonly showAllValue = toSignal(this.showAll.valueChanges, { initialValue: false });
  protected readonly hasIneligible = computed(() => (this.people() ?? []).some((person) => person.eligible === false));
  /** The users whose profile prepares segments (or whose profile is unknown), those already managers, and all with "Ver todos". */
  protected readonly shownPeople = computed(() =>
    (this.people() ?? []).filter((person) => person.eligible !== false || this.showAllValue() || this.picked().has(person.id))
  );
  protected readonly lines = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.lines : [];
  });

  constructor() {
    void this.reload();
  }

  protected names(line: BudgetLineManagerResponse): string {
    return line.managers.map((manager) => manager.name ?? '—').join(', ');
  }

  protected async reload(): Promise<void> {
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listBudgetLineManagers());
      this.load.set({ state: 'ready', lines: answer.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  protected edit(line: BudgetLineManagerResponse): void {
    // While a line saves no other editor opens: the save closes whichever is open, and its picks with it.
    if (this.saving()) return;
    this.failure.set(null);
    this.editing.set(line);
    this.picked.set(new Set(line.managers.map((manager) => manager.id)));
    if (this.people() === null) void this.loadPeople(line);
  }

  protected cancel(): void {
    this.editing.set(null);
  }

  protected toggle(id: string, checked: boolean): void {
    const next = new Set(this.picked());
    if (checked) next.add(id);
    else next.delete(id);
    this.picked.set(next);
  }

  /**
   * The company's active users, read with `user.read`; the managers already set stay listed even when it is not held. Whether a user's
   * profile grants `budget_segment.prepare` is read from the profiles with `profile.read` (ADMIN only); without it every user is offered.
   */
  private async loadPeople(line: BudgetLineManagerResponse): Promise<void> {
    const people = new Map<string, Person>(
      line.managers.map((manager) => [manager.id, { id: manager.id, name: manager.name ?? '—', eligible: null }])
    );
    const preparing = await this.profilesThatPrepare();
    if (this.session.can('user.read')) {
      try {
        for (let page = 1; ; page++) {
          const answer = await firstValueFrom(this.auth.listUsers({ query: { page, size: PAGE } }));
          for (const user of answer.items) {
            if (user.status !== 'ACTIVE') continue;
            const eligible = preparing === null ? null : !!user.profile && preparing.has(user.profile.id);
            people.set(user.id, { id: user.id, name: user.name, eligible });
          }
          if (!answer.page.hasNext) break;
        }
      } catch {
        // The managers already set are still offered.
      }
    }
    this.people.set([...people.values()].sort((a, b) => a.name.localeCompare(b.name)));
  }

  /** The ids of the profiles that grant the permission to prepare segments, or null when the session cannot read the profiles. */
  private async profilesThatPrepare(): Promise<ReadonlySet<string> | null> {
    if (!this.session.can('profile.read')) return null;
    try {
      const answer = await firstValueFrom(this.auth.listProfiles());
      return new Set(answer.items.filter((profile) => profile.permissions.includes(PREPARE)).map((profile) => profile.id));
    } catch {
      return null;
    }
  }

  /** UC-REP-031: the whole set of the line's managers. */
  protected async save(): Promise<void> {
    const line = this.editing();
    if (!line || this.saving()) return;
    this.saving.set(true);
    this.failure.set(null);
    try {
      await firstValueFrom(this.api.setBudgetLineManagers({ businessLineId: line.businessLine.id, userIds: [...this.picked()] }));
      this.toast.success('reporting.managers.saved');
      this.editing.set(null);
      await this.reload();
    } catch (error) {
      const failed = toApiError(error);
      this.failure.set({ key: errorKey(failed.code), params: { ...failed.params } });
    } finally {
      this.saving.set(false);
    }
  }
}
