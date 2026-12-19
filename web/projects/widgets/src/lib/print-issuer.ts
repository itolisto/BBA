import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { OrgApi } from '@bba/api/org';
import { SessionStore } from '@bba/core';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

/**
 * The issuer's heading of a printed document: the company's legal name and NIT (UC-ORG-001, open to any session), or its name in
 * the system while the profile was never saved or cannot be read. The reports' paper heading (`bba-report-header`) and the entry's
 * voucher (UC-JRN-003 A1) both begin with it. The profile is read once, when the document is about to print: call [load] first.
 */
@Component({
  selector: 'bba-print-issuer',
  imports: [TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <p class="company" data-testid="print-company">{{ legalName() ?? session.me()?.tenant?.name }}</p>
    @if (nit(); as nit) {
      <p class="nit" data-testid="print-nit">{{ 'widgets.printIssuer.nit' | translate: { nit } }}</p>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    p {
      margin: 0;
    }
    .company {
      font-weight: var(--font-weight-semibold);
    }
    .nit {
      color: var(--text-secondary);
    }
  `
})
export class PrintIssuerComponent {
  private readonly org = inject(OrgApi);
  protected readonly session = inject(SessionStore);
  protected readonly legalName = signal<string | null>(null);
  protected readonly nit = signal<string | null>(null);
  private loaded = false;

  /** Reads the company's profile the first time; a failure leaves the name in the system. */
  async load(): Promise<void> {
    if (this.loaded) return;
    try {
      const company = await firstValueFrom(this.org.getCompany());
      this.legalName.set(company.legalName ?? null);
      this.nit.set(company.nit ?? null);
      this.loaded = true;
    } catch {
      // The heading keeps the company's name in the system.
    }
  }
}
