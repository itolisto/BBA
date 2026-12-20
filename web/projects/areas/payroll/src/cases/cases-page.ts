import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { FiltersBarComponent, PageHeaderComponent, type SelectOption, SelectComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { HeldCasesPanel } from './cases-panel';
import { CASE_STAGES, type CaseStage, stageOf } from './cases-rules';

/**
 * "Casos retenidos" (UC-PRL-080; RUN-1): the cases Gerencia held out of the approved runs, by stage (`?etapa=`), where the accountant
 * answers and Gerencia releases or sends back (UC-PRL-077..079). The line "Casos retenidos" of "Por atender" opens it.
 */
@Component({
  selector: 'bba-payroll-cases-page',
  imports: [PageHeaderComponent, FiltersBarComponent, SelectComponent, HeldCasesPanel, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'payroll.cases.title' | translate" [subtitle]="'payroll.cases.subtitle' | translate" />
    <bba-filters-bar>
      <bba-select
        data-testid="filter-stage"
        [label]="'payroll.cases.columns.stage' | translate"
        [control]="stageControl"
        [options]="stageOptions"
        [emptyLabel]="'payroll.runs.filters.all' | translate"
      />
    </bba-filters-bar>
    <bba-held-cases-panel [stages]="stages()" />
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
  `
})
export class PayrollCasesPage implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly translate = inject(TranslateService);
  private readonly destroyRef = inject(DestroyRef);

  protected readonly stageControl = new FormControl<string | null>(null);
  protected readonly stages = signal<CaseStage[]>([]);
  protected readonly stageOptions: SelectOption[] = CASE_STAGES.map((stage) => ({
    value: stage,
    label: this.translate.instant(`payroll.cases.stage.${stage}`)
  }));

  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
      const stage = stageOf(params.get('etapa'));
      this.stageControl.setValue(stage, { emitEvent: false });
      this.stages.set(stage ? [stage] : []);
    });
    this.stageControl.valueChanges.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((value) => {
      void this.router.navigate([], { queryParams: { etapa: value || null }, queryParamsHandling: 'merge' });
    });
  }
}
