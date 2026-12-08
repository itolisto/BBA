import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import type { ApprovalPlan } from '@bba/api';
import { AprApi } from '@bba/api/apr';
import { type ApiError, toApiError } from '@bba/core';
import { CardComponent, ErrorStateComponent, SpinnerComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { barText, permissionParts, subjectText, tierText } from './plan-texts';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: ApprovalPlan[] };

/**
 * "Planes de autorización" and "Segregación de funciones" (UC-APR-001, A1): the plans the engine runs, read only, from one answer.
 * The route's `view` picks the tab: the plans' steps by amount, or each plan's bars of segregation and the rules every document
 * follows (BR-APR-007, BR-APR-002).
 */
@Component({
  selector: 'bba-approval-plans-page',
  imports: [CardComponent, SpinnerComponent, ErrorStateComponent, TranslatePipe],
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
        @if (view() === 'plans') {
          <p class="text-secondary intro">{{ 'auth.plans.intro' | translate }}</p>
          <div class="cards" data-testid="approval-plans">
            @for (plan of $any(load()).items; track plan.subjectType) {
              <bba-card [heading]="subject(plan.subjectType)" [attr.data-subject]="plan.subjectType">
                <span meta class="text-secondary">
                  {{ 'auth.plans.submit' | translate }}
                  @for (code of plan.submitPermissions; track code; let last = $last) {
                    {{ permission(code) }}{{ last ? '' : ', ' }}
                  }
                </span>
                @for (tier of plan.tiers; track $index; let t = $index) {
                  <section class="tier" [attr.data-tier]="t">
                    <h3 class="tier-title">{{ tierLabel(plan, t) }}</h3>
                    <ol class="steps">
                      @for (step of tier.steps; track $index) {
                        <li [attr.data-kind]="step.kind">
                          <span class="kind">{{ 'auth.plans.step.' + step.kind | translate }}</span>
                          @for (code of step.permissions; track code; let last = $last) {
                            {{ permission(code) }}{{ last ? '' : ' + ' }}
                          }
                        </li>
                      }
                    </ol>
                  </section>
                }
              </bba-card>
            }
          </div>
        } @else {
          <p class="text-secondary intro">{{ 'auth.plans.segregationIntro' | translate }}</p>
          <div class="cards" data-testid="segregation">
            @for (plan of $any(load()).items; track plan.subjectType) {
              <bba-card [heading]="subject(plan.subjectType)" [attr.data-subject]="plan.subjectType">
                <ul class="bars">
                  @for (bar of plan.segregation; track bar) {
                    <li [attr.data-bar]="bar">{{ text(barText(bar)) }}</li>
                  }
                </ul>
              </bba-card>
            }
            <bba-card [heading]="'auth.plans.everyDocument' | translate" data-testid="segregation-general">
              <ul class="bars">
                <li>{{ 'auth.plans.noVoidByAuthor' | translate }}</li>
                <li>{{ 'auth.plans.adminBound' | translate }}</li>
              </ul>
            </bba-card>
          </div>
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
    .intro {
      margin: 0;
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

  private readonly api = inject(AprApi);
  private readonly translate = inject(TranslateService);
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly barText = barText;

  ngOnInit(): void {
    void this.reload();
  }

  protected text(value: { key: string; params: Record<string, unknown> }): string {
    return this.instant(value.key, value.params);
  }

  protected subject(type: string): string {
    return this.text(subjectText(type));
  }

  protected tierLabel(plan: ApprovalPlan, index: number): string {
    return this.text(
      tierText(
        plan.tiers.map((tier) => tier.upTo),
        index
      )
    );
  }

  /** "Revisar · Proveedores", or the code itself when the profiles' cards have no name for it. */
  protected permission(code: string): string {
    const parts = permissionParts(code);
    return parts ? `${this.instant(parts.action)} · ${this.instant(parts.resource)}` : code;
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
