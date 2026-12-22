import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import type { CompanyExportResponse } from '@bba/api';
import { OrgApi } from '@bba/api/org';
import { IdempotencyKey, type ApiError, errorKey, toApiError } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  InfoTipComponent,
  PageHeaderComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  formatCount,
  formatInstant
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { exportTone, formatBytes, hasPending } from './backups-rules';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: CompanyExportResponse[] };

/** How often a page with an export being prepared asks again (UC-ORG-006). */
const POLL_MS = 3000;

/**
 * "Exportar datos de la empresa" (UC-ORG-005..007, `company.export`, BR-ORG-004, BR-ORG-005): the company's data as a ZIP of CSV files.
 * "Exportar datos" starts the export (a background job, ADR-0026); the list follows it while one is being prepared, and "Descargar"
 * opens a link to the file of a ready one for seven days. Only one export is prepared at a time, so the button waits for it.
 */
@Component({
  selector: 'bba-backups-page',
  imports: [
    PageHeaderComponent,
    CardComponent,
    ButtonComponent,
    TableComponent,
    StatusTagComponent,
    SpinnerComponent,
    ErrorStateComponent,
    EmptyStateComponent,
    InfoTipComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-page-header [title]="'org.backups.title' | translate" [subtitle]="'org.backups.subtitle' | translate" />

    <bba-card [heading]="'org.backups.export.heading' | translate" data-testid="backups-export">
      <p class="text-secondary note">{{ 'org.backups.export.note' | translate }}</p>
      <div class="form-actions">
        <bba-button
          variant="filled"
          icon="download"
          data-testid="export-start"
          [label]="'org.backups.export.start' | translate"
          [disabled]="pending() || load().state === 'loading'"
          (clicked)="start()"
        />
        <bba-info-tip text="org.backups.export.tip" [topic]="'org.backups.export.start' | translate" />
        @if (pending()) {
          <span class="text-secondary" data-testid="export-running">{{ 'org.backups.export.running' | translate }}</span>
        }
      </div>
    </bba-card>

    <bba-card [heading]="'org.backups.list.heading' | translate" data-testid="backups-list">
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'org.backups.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if (items().length === 0) {
            <bba-empty-state
              icon="folder"
              data-testid="exports-empty"
              [title]="'org.backups.list.emptyTitle' | translate"
              [body]="'org.backups.list.emptyBody' | translate"
            />
          } @else {
            <bba-table data-testid="exports" [label]="'org.backups.list.heading' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'org.backups.list.requested' | translate }}</th>
                  <th scope="col">{{ 'org.backups.list.state' | translate }}</th>
                  <th scope="col" class="num">{{ 'org.backups.list.tables' | translate }}</th>
                  <th scope="col" class="num">{{ 'org.backups.list.rows' | translate }}</th>
                  <th scope="col" class="num">{{ 'org.backups.list.size' | translate }}</th>
                  <th scope="col">{{ 'org.backups.list.expires' | translate }}</th>
                  <th scope="col" class="num">{{ 'org.backups.list.downloads' | translate }}</th>
                  <th scope="col">
                    <span class="visually-hidden">{{ 'org.backups.list.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (item of items(); track item.id) {
                  <tr data-testid="export-row" [attr.data-state]="item.status">
                    <td class="cell-nowrap">{{ instant(item.createdAt) }}</td>
                    <td>
                      <bba-status-tag [tone]="tone(item.status)" [label]="'org.backups.states.' + item.status | translate" />
                      @if (item.status === 'PENDING') {
                        <span class="caption text-secondary block" data-testid="export-progress">
                          {{ 'org.backups.list.progress' | translate: { done: item.progressDone, total: item.progressTotal } }}
                        </span>
                      }
                    </td>
                    <td class="num">{{ item.tableCount === null || item.tableCount === undefined ? '—' : count(item.tableCount) }}</td>
                    <td class="num">{{ item.rowCount === null || item.rowCount === undefined ? '—' : count(item.rowCount) }}</td>
                    <td class="num">{{ item.sizeBytes === null || item.sizeBytes === undefined ? '—' : bytes(item.sizeBytes) }}</td>
                    <td class="cell-nowrap">{{ item.expiresAt ? instant(item.expiresAt) : '—' }}</td>
                    <td class="num">{{ item.downloadedCount }}</td>
                    <td class="actions-col">
                      @if (item.status === 'READY') {
                        <bba-button
                          size="sm"
                          variant="text"
                          icon="download"
                          data-testid="export-download"
                          [label]="'org.backups.list.download' | translate"
                          [loading]="downloading() === item.id"
                          [disabled]="downloading() !== null"
                          (clicked)="download(item)"
                        />
                      }
                    </td>
                  </tr>
                }
              </tbody>
            </bba-table>
          }
        }
      }
    </bba-card>
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .note {
      margin: 0 0 var(--space-3);
    }
    .form-actions {
      display: flex;
      align-items: center;
      gap: var(--space-3);
    }
    .block {
      display: block;
    }
  `
})
export class BackupsPage implements OnInit {
  private readonly api = inject(OrgApi);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly destroy = inject(DestroyRef);
  private readonly key = new IdempotencyKey();

  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly items = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.items : [];
  });
  protected readonly pending = computed(() => hasPending(this.items()));
  protected readonly downloading = signal<string | null>(null);
  private timer: ReturnType<typeof setTimeout> | null = null;

  ngOnInit(): void {
    this.destroy.onDestroy(() => this.stopPolling());
    void this.reload();
  }

  protected tone(status: string): 'warning' | 'success' | 'danger' | 'neutral' {
    return exportTone(status);
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected count(value: number): string {
    return formatCount(value);
  }

  protected bytes(value: number): string {
    return formatBytes(value);
  }

  protected async start(): Promise<void> {
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'org.backups.confirm.title',
        message: 'org.backups.confirm.message',
        warning: 'org.backups.confirm.warning',
        confirmLabel: 'org.backups.confirm.confirm',
        icon: 'download',
        action: () => this.api.requestCompanyExport({ header: { 'Idempotency-Key': this.key.current() } }),
        refresh: () => this.reload()
      })
    ).catch(() => false);
    if (confirmed) {
      this.key.renew();
      this.toast.success('org.backups.started');
    } else await this.reload();
  }

  protected async download(item: CompanyExportResponse): Promise<void> {
    if (this.downloading()) return;
    this.downloading.set(item.id);
    try {
      const link = await firstValueFrom(this.api.downloadCompanyExport({ path: { id: item.id } }));
      window.location.assign(link.url);
      await this.reload();
    } catch (error) {
      this.toast.error(errorKey(toApiError(error).code));
      await this.reload();
    } finally {
      this.downloading.set(null);
    }
  }

  protected async reload(): Promise<void> {
    this.stopPolling();
    if (this.load().state === 'error') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listCompanyExports({ query: { size: 20 } }));
      this.load.set({ state: 'ready', items: answer.items });
      if (hasPending(answer.items)) this.timer = setTimeout(() => void this.reload(), POLL_MS);
    } catch (error) {
      this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  private stopPolling(): void {
    if (this.timer !== null) clearTimeout(this.timer);
    this.timer = null;
  }
}
