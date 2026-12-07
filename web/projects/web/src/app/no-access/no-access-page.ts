import { ChangeDetectionStrategy, Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { CardComponent } from '@bba/ui/card';
import { PageHeaderComponent } from '@bba/ui/page-header';
import { TranslatePipe } from '@ngx-translate/core';

/** A screen the user may not open, reached by a direct link (UC-AUTH-004 TC-08, UC-COA-001 E1). The server refuses it too. */
@Component({
  selector: 'bba-no-access-page',
  imports: [PageHeaderComponent, CardComponent, RouterLink, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'web.noAccess.title' | translate" />
    <bba-card data-testid="no-access">
      <p>{{ 'web.noAccess.body' | translate }}</p>
      <p>
        <a routerLink="/">{{ 'web.noAccess.home' | translate }}</a>
      </p>
    </bba-card>
  `,
  styles: `
    bba-card {
      max-width: 45rem;
    }
    a {
      color: var(--accent-text);
    }
  `
})
export class NoAccessPage {}
