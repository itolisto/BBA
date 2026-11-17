import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { SessionStore } from '@bba/core';
import { BannerComponent, CardComponent, KeyValueComponent, PageHeaderComponent } from '@bba/ui';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';

/** Home after sign-in (UC-AUTH-001 step 11). A user without a profile is told no access has been assigned (UC-AUTH-001 A4). */
@Component({
  selector: 'bba-home-page',
  imports: [PageHeaderComponent, CardComponent, KeyValueComponent, BannerComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'web.home.title' | translate" [subtitle]="'web.home.welcome' | translate: { name: me()?.user?.name }" />
    <div class="stack">
      @if (noAccess()) {
        <bba-banner tone="warning" data-testid="no-access-notice">{{ 'web.home.noAccess' | translate }}</bba-banner>
      }
      <bba-card [heading]="'web.home.sessionHeading' | translate">
        <bba-key-value [items]="facts()" />
      </bba-card>
    </div>
  `,
  styles: `
    .stack {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
      max-width: 45rem;
    }
  `
})
export class HomePage {
  private readonly store = inject(SessionStore);
  private readonly translate = inject(TranslateService);
  protected readonly me = this.store.me;
  protected readonly noAccess = computed(() => this.store.permissions().size === 0);
  protected readonly facts = computed(() => {
    const me = this.me();
    const t = (key: string) => this.translate.instant(key) as string;
    return [
      { label: t('web.home.company'), value: me?.tenant.name ?? null },
      { label: t('web.home.user'), value: me?.user.name ?? null },
      { label: t('web.home.email'), value: me?.user.email ?? null },
      { label: t('web.home.profile'), value: me?.profile?.name ?? null }
    ];
  });
}
