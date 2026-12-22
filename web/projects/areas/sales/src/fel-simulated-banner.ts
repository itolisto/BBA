import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { IntApi } from '@bba/api/int';
import { BannerComponent } from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';

/**
 * A thin notice on the invoicing screens (Nueva factura, Punto de venta) while the FEL connection is the simulated certifier
 * (UX-26, `getIntegrationsStatus`): the invoices issued are not sent to the SAT and have no fiscal validity. It shows nothing while
 * the status is loading, when it cannot be read, or when the certifier is a real one.
 */
@Component({
  selector: 'bba-fel-simulated-banner',
  imports: [BannerComponent, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (simulated()) {
      <bba-banner tone="warning" data-testid="fel-simulated-banner">{{ 'sales.felSimulated.banner' | translate }}</bba-banner>
    }
  `,
  styles: `
    :host {
      display: block;
    }
    :host:has(bba-banner) {
      margin-block-end: var(--space-3);
    }
  `
})
export class FelSimulatedBannerComponent implements OnInit {
  private readonly api = inject(IntApi);
  protected readonly simulated = signal(false);

  async ngOnInit(): Promise<void> {
    try {
      const status = await firstValueFrom(this.api.getIntegrationsStatus());
      this.simulated.set(status.fel?.connection === 'SIMULATED');
    } catch {
      this.simulated.set(false);
    }
  }
}
