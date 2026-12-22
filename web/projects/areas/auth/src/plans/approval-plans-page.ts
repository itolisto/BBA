import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router } from '@angular/router';
import type { ApprovalPlan } from '@bba/api';
import { AprApi } from '@bba/api/apr';
import { type ApiError, toApiError } from '@bba/core';
import {
  BannerComponent,
  CardComponent,
  ErrorStateComponent,
  InfoTipComponent,
  type SelectOption,
  SelectComponent,
  SpinnerComponent,
  StatusTagComponent,
  SwitchComponent,
  formatCount
} from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { permissionPhrase } from '../permission-labels';
import { barText, moduleText, subjectNote, subjectText, tierText, unnamedStepText } from './plan-texts';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ApprovalPlan[] };

/** The plans of one module, under its heading. */
interface ModuleGroup {
  readonly module: string;
  readonly plans: ApprovalPlan[];
}

/**
 * "Planes de autorización" and "Segregación de funciones" (UC-APR-001, A1): the plans the engine runs, read only, from one answer.
 * The route's `view` picks the tab: the plans' steps by amount, or each plan's bars of segregation. Both list the same plans under
 * the same module headings, with a module filter (`?modulo=`), and open with the rule every document follows (BR-APR-007, BR-APR-002).
 * A permission reads "Verbo + recurso" ("Aprobar ajustes de inventario"); a step that names none says who decides it (AUTH-03).
 */
@Component({
  selector: 'bba-approval-plans-page',
  imports: [
    BannerComponent,
    CardComponent,
    SpinnerComponent,
    ErrorStateComponent,
    InfoTipComponent,
    SelectComponent,
    StatusTagComponent,
    SwitchComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @switch (load().state) {
      @case ('loading') {
        <bba-spinner [label]="'auth.plans.loading' | translate" />
      }
      @case ('error') {
        <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
      }
      @default {
        <bba-banner tone="info" data-testid="segregation-general">
          <strong>{{ 'auth.plans.everyDocument' | translate }}</strong>
          <ul class="rules">
            <li>{{ 'auth.plans.noVoidByAuthor' | translate }}</li>
            <li>{{ 'auth.plans.adminBound' | translate }}</li>
          </ul>
        </bba-banner>
        <div class="bar">
          <p class="text-secondary intro">
            {{ (view() === 'plans' ? 'auth.plans.intro' : 'auth.plans.segregationIntro') | translate }}
            @if (view() === 'plans') {
              <bba-info-tip text="auth.plans.hint.tierInfo" [topic]="'auth.plans.tiersTopic' | translate" />
            }
          </p>
          <bba-select
            class="module"
            data-testid="module-filter"
            [label]="'auth.plans.moduleFilter' | translate"
            [control]="module"
            [options]="moduleOptions()"
            [emptyLabel]="'auth.plans.allModules' | translate"
          />
        </div>
        <div class="counts">
          <p class="text-secondary count" data-testid="plan-count">
            {{ (moduleFilter() ? 'auth.plans.countFiltered' : 'auth.plans.count') | translate: { count: formatCount(shown()) } }}
          </p>
          @if (unused() > 0) {
            <p class="text-secondary count" data-testid="hidden-plans">
              {{ (showAll.value ? 'auth.plans.unusedShown' : 'auth.plans.unusedHidden') | translate: { count: formatCount(unused()) } }}
            </p>
            <bba-switch class="show-all" data-testid="show-all-plans" [label]="'auth.plans.showAll' | translate" [control]="showAll" />
          }
        </div>
        <div class="groups" [attr.data-testid]="view() === 'plans' ? 'approval-plans' : 'segregation'">
          @for (group of groups(); track group.module) {
            <section class="module-group" [attr.data-module]="group.module">
              <h2 class="module-title">{{ text(moduleKey(group.module)) }}</h2>
              <div class="cards">
                @for (plan of group.plans; track plan.subjectType) {
                  <bba-card [heading]="subject(plan.subjectType)" [attr.data-subject]="plan.subjectType">
                    @if (!plan.inUse) {
                      <bba-status-tag class="unused" data-testid="plan-unused" tone="neutral" [label]="'auth.plans.unused' | translate" />
                    }
                    @if (note(plan.subjectType); as sentence) {
                      <p class="text-secondary note">{{ sentence }}</p>
                    }
                    @if (view() === 'plans') {
                      <p class="text-secondary submit">
                        {{ 'auth.plans.submit' | translate }}
                        {{ permissions(plan.submitPermissions, ', ') }}
                      </p>
                      @for (tier of plan.tiers; track $index; let t = $index) {
                        <section class="tier" [attr.data-tier]="t">
                          <h3 class="tier-title">{{ tierLabel(plan, t) }}</h3>
                          <ol class="steps">
                            @for (step of tier.steps; track $index) {
                              <li [attr.data-kind]="step.kind">
                                <span class="kind">{{ 'auth.plans.step.' + step.kind | translate }}</span>
                                @if (step.permissions.length > 0) {
                                  {{ permissions(step.permissions, ' + ') }}
                                } @else {
                                  <span class="text-secondary" data-testid="unnamed-step">{{ text(unnamed(plan.subjectType)) }}</span>
                                }
                              </li>
                            }
                          </ol>
                        </section>
                      }
                    } @else {
                      <ul class="bars">
                        @for (bar of plan.segregation; track bar) {
                          <li [attr.data-bar]="bar">{{ text(barText(bar)) }}</li>
                        }
                      </ul>
                    }
                  </bba-card>
                }
              </div>
            </section>
          }
        </div>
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
    .bar {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
    }
    .intro {
      flex: 1 1 24rem;
      margin: 0;
    }
    .module {
      flex: 0 0 16rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
    .counts {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-2) var(--space-4);
    }
    .unused {
      margin-block-end: var(--space-2);
    }
    .count,
    .note,
    .submit {
      margin: 0;
    }
    .rules {
      margin: var(--space-1) 0 0;
      padding-inline-start: var(--space-5);
    }
    .groups {
      display: flex;
      flex-direction: column;
      gap: var(--space-5);
    }
    .module-group {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .module-title {
      margin: 0;
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .cards {
      display: grid;
      grid-template-columns: repeat(auto-fill, minmax(min(100%, 22rem), 1fr));
      gap: var(--space-4);
    }
    .tier + .tier {
      margin-top: var(--space-3);
    }
    .tier-title {
      margin: 0 0 var(--space-1);
      font-size: var(--font-size-body);
      font-weight: var(--font-weight-semibold);
    }
    .steps,
    .bars {
      margin: 0;
      padding-inline-start: var(--space-5);
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .kind {
      font-weight: var(--font-weight-semibold);
      margin-inline-end: var(--space-1);
    }
  `
})
export class ApprovalPlansPage implements OnInit {
  /** From the route's data: the plans' tab or the segregation tab. */
  readonly view = input<'plans' | 'segregation'>('plans');
  /** The module the list is cut to (`?modulo=purchasing`); none lists every module. */
  readonly modulo = input<string | undefined>();

  private readonly api = inject(AprApi);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly destroy = inject(DestroyRef);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly module = new FormControl<string | null>(null);
  /** UX-29: the plans of modules the company does not use stay hidden until this is on. */
  protected readonly showAll = new FormControl(false, { nonNullable: true });
  private readonly showAllValue = toSignal(this.showAll.valueChanges, { initialValue: false });
  protected readonly barText = barText;
  protected readonly unnamed = unnamedStepText;
  protected readonly formatCount = formatCount;
  protected readonly moduleKey = moduleText;

  /** The plans on screen: the ones the company uses, or every one while "Ver todos" is on (UC-APR-001, revision UX-29). */
  private readonly visible = computed(() => {
    const load = this.load();
    if (load.state !== 'ready') return [];
    return this.showAllValue() ? load.items : load.items.filter((plan) => plan.inUse);
  });
  /** How many plans of modules the company does not use the answer holds. */
  protected readonly unused = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.items.filter((plan) => !plan.inUse).length : 0;
  });
  /** Every module of the answer, in the answer's order (module, then subject type). */
  private readonly modules = computed(() => [...new Set(this.visible().map((plan) => plan.module))]);
  protected readonly moduleOptions = computed<SelectOption[]>(() =>
    this.modules().map((module) => ({ value: module, label: this.text(moduleText(module)) }))
  );
  protected readonly moduleFilter = computed(() => {
    const wanted = this.modulo();
    return wanted && this.modules().includes(wanted) ? wanted : null;
  });
  protected readonly groups = computed<ModuleGroup[]>(() => {
    const only = this.moduleFilter();
    return this.modules()
      .filter((module) => !only || module === only)
      .map((module) => ({ module, plans: this.visible().filter((plan) => plan.module === module) }));
  });
  protected readonly shown = computed(() => this.groups().reduce((sum, group) => sum + group.plans.length, 0));

  ngOnInit(): void {
    this.module.setValue(this.moduloValue(), { emitEvent: false });
    this.module.valueChanges
      .pipe(takeUntilDestroyed(this.destroy))
      .subscribe((value) => void this.router.navigate([], { queryParams: { modulo: value }, queryParamsHandling: 'merge' }));
    void this.reload();
  }

  private moduloValue(): string | null {
    return this.modulo() ?? null;
  }

  /** A translation key, or the text itself when it is not one of this area's keys (an unknown subject type or module keeps its code, never through translate). */
  protected text(value: { key: string; params: Record<string, unknown> }): string {
    return value.key.startsWith('auth.') ? this.instant(value.key, value.params) : value.key;
  }

  protected subject(type: string): string {
    return this.text(subjectText(type));
  }

  protected note(type: string): string | null {
    const note = subjectNote(type);
    return note ? this.text(note) : null;
  }

  protected tierLabel(plan: ApprovalPlan, index: number): string {
    return this.text(
      tierText(
        plan.tiers.map((tier) => tier.upTo),
        index
      )
    );
  }

  /** "Aprobar ajustes de inventario", or the code itself when the profiles' labels have no name for it. */
  protected permissions(codes: readonly string[], separator: string): string {
    const lookup = {
      resource: (code: string) => this.instant(`auth.resources.${code}`),
      action: (code: string) => this.instant(`auth.actions.${code}`)
    };
    return codes.map((code) => permissionPhrase(code, lookup) ?? code).join(separator);
  }

  private instant(key: string, params: Record<string, unknown> = {}): string {
    return this.translate.instant(key, params) as string;
  }

  protected async reload(): Promise<void> {
    this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listApprovalPlans());
      this.load.set({ state: 'ready', items: answer.items });
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }
}
