import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { RouterOutlet } from '@angular/router';
import { PageHeaderComponent, type TabLink, TabsComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

const BASE = '/organizacion/dimensiones';

/**
 * "Dimensiones y centros de costo" (UC-DIM-001): the header and five tabs, each a route, so the chosen tab is in the URL. The
 * first is the organisation's overview, the prototype's "Estructura Organizacional".
 */
@Component({
  selector: 'bba-dimensions-layout',
  imports: [PageHeaderComponent, TabsComponent, RouterOutlet, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'org.dim.title' | translate" [subtitle]="'org.dim.subtitle' | translate" />
    <bba-tabs [label]="'org.dim.title' | translate" [tabs]="tabs()">
      <router-outlet />
    </bba-tabs>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
  `
})
export class DimensionsLayout {
  private readonly translate = inject(TranslateService);

  protected readonly tabs = computed<TabLink[]>(() =>
    [
      { id: 'structure', key: 'org.dim.tabs.structure', route: BASE },
      { id: 'branches', key: 'org.dim.tabs.branches', route: `${BASE}/sucursales` },
      { id: 'cost-centers', key: 'org.dim.tabs.costCenters', route: `${BASE}/centros-de-costo` },
      { id: 'business-lines', key: 'org.dim.tabs.businessLines', route: `${BASE}/lineas-de-negocio` },
      { id: 'projects', key: 'org.dim.tabs.projects', route: `${BASE}/proyectos` }
    ].map((tab) => ({ id: tab.id, label: this.translate.instant(tab.key) as string, route: tab.route }))
  );
}
