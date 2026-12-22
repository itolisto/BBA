import { ChangeDetectionStrategy, Component, effect, inject, input, signal, untracked } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { SupplierDocumentResponse, SupplierResponse } from '@bba/api';
import { SupApi } from '@bba/api/sup';
import { type ApiError, SessionStore, toApiError, ActionLock } from '@bba/core';
import {
  ButtonComponent,
  CardComponent,
  ConfirmDialogService,
  EmptyStateComponent,
  ErrorStateComponent,
  SpinnerComponent,
  StatusTagComponent,
  TableComponent,
  ToastService,
  dialogSize,
  formatInstant
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { linkExpired } from '../common/file-store';
import { DocumentDialog, type DocumentDialogData, type DocumentDialogResult } from './document-dialog';
import { DOCUMENTS_LIVE_MAX, documentSize } from './supplier-rules';
import { runFromTrigger } from '../common/run-from-trigger';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; items: SupplierDocumentResponse[] };

const REASON_LENGTH = 500;

/**
 * The tab "Documentos" of a supplier's page (UC-SUP-020..023; BR-SUP-020; V231's "Expediente documental"): every document, the
 * removed ones kept with who, when and why, newest first. "Abrir" follows the document's presigned link (a PDF downloads, an image
 * opens, ADR-0019 as amended); a link about to expire is read again first. "Agregar documento" for `supplier.update`; "Retirar"
 * only for who holds both `supplier.update` and `supplier.block`, with a reason. Each change sends the supplier's version on
 * screen and tells the page, which reads the supplier again (`changed`).
 */
@Component({
  selector: 'bba-supplier-documents',
  imports: [
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    SpinnerComponent,
    StatusTagComponent,
    TableComponent,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-card data-testid="documents-section" [heading]="'partners.documents.title' | translate">
      @if (canAdd) {
        <div class="head">
          <span class="text-secondary">{{ 'partners.documents.note' | translate: { max: liveMax } }}</span>
          <bba-button
            variant="outlined"
            icon="upload"
            data-testid="add-document"
            [label]="'partners.documents.add' | translate"
            [disabled]="lock().running()"
            (clicked)="add()"
          />
        </div>
      }
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner [label]="'partners.documents.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state [error]="$any(load()).error" (retry)="reload()" />
        }
        @default {
          @if ($any(load()).items.length === 0) {
            <bba-empty-state data-testid="no-documents" icon="folder" [title]="'partners.documents.none' | translate" />
          } @else {
            <bba-table data-testid="documents" [label]="'partners.documents.title' | translate">
              <thead>
                <tr>
                  <th scope="col">{{ 'partners.documents.name' | translate }}</th>
                  <th scope="col">{{ 'partners.documents.type' | translate }}</th>
                  <th scope="col" class="num">{{ 'partners.documents.size' | translate }}</th>
                  <th scope="col">{{ 'partners.documents.date' | translate }}</th>
                  <th scope="col">{{ 'partners.documents.by' | translate }}</th>
                  <th scope="col">{{ 'partners.documents.status' | translate }}</th>
                  <th scope="col">
                    <span class="sr-only">{{ 'partners.documents.actions' | translate }}</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                @for (doc of $any(load()).items; track doc.id) {
                  <tr data-testid="document-row" [attr.data-status]="doc.status">
                    <th scope="row">
                      <span class="name">{{ doc.name }}</span>
                      @if (doc.status === 'RETIRADO') {
                        <span class="text-caption text-secondary removed" data-testid="document-removed">{{
                          'partners.documents.removedNote'
                            | translate
                              : {
                                  name: doc.removedBy?.name ?? ('partners.round.unknownUser' | translate),
                                  date: instant(doc.removedAt!),
                                  reason: doc.removedReason
                                }
                        }}</span>
                      }
                    </th>
                    <td>{{ 'partners.documents.types.' + doc.contentType | translate }}</td>
                    <td class="num cell-nowrap">{{ size(doc.size) }}</td>
                    <td class="cell-nowrap">{{ instant(doc.createdAt) }}</td>
                    <td>{{ doc.createdBy.name ?? ('partners.round.unknownUser' | translate) }}</td>
                    <td>
                      <bba-status-tag
                        [tone]="doc.status === 'VIGENTE' ? 'success' : 'neutral'"
                        [label]="'partners.documents.statuses.' + doc.status | translate"
                      />
                    </td>
                    <td class="row-actions">
                      @if (doc.download) {
                        <bba-button
                          variant="text"
                          size="sm"
                          icon="description"
                          data-testid="open-document"
                          [label]="'partners.documents.open' | translate"
                          [ariaLabel]="('partners.documents.open' | translate) + ' ' + doc.name"
                          (clicked)="open(doc)"
                        />
                      }
                      @if (doc.status === 'VIGENTE' && canRemove) {
                        <bba-button
                          variant="text"
                          size="sm"
                          icon="playlist_remove"
                          data-testid="remove-document"
                          [label]="'partners.documents.remove' | translate"
                          [ariaLabel]="('partners.documents.remove' | translate) + ' ' + doc.name"
                          [disabled]="lock().running()"
                          (clicked)="remove(doc)"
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
    .head {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-3);
      margin-bottom: var(--space-3);
    }
    .name,
    .removed {
      display: block;
    }
    .name {
      font-weight: var(--font-weight-semibold);
    }
    .removed {
      font-weight: var(--font-weight-regular);
    }
    .row-actions {
      white-space: nowrap;
      text-align: end;
    }
  `
})
export class SupplierDocuments {
  readonly supplier = input.required<SupplierResponse>();
  /** The page's lock: a document and the supplier's own writes must not overlap. */
  readonly lock = input.required<ActionLock>();
  /** Reads the supplier again: a document attached or removed raises its version (UC-SUP-022, UC-SUP-023). */
  readonly refreshSupplier = input.required<() => Promise<void>>();

  private readonly api = inject(SupApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);
  private readonly session = inject(SessionStore);

  protected readonly canAdd = this.session.can('supplier.update');
  /** UC-SUP-023: removing needs both codes, so who attaches documents cannot remove one alone. */
  protected readonly canRemove = this.session.can('supplier.update') && this.session.can('supplier.block');
  protected readonly liveMax = DOCUMENTS_LIVE_MAX;
  protected readonly load = signal<Load>({ state: 'loading' });
  private generation = 0;

  constructor() {
    effect(() => {
      this.supplier().id;
      untracked(() => void this.reload());
    });
  }

  protected instant(iso: string): string {
    return formatInstant(iso);
  }

  protected size(bytes: number): string {
    return documentSize(bytes);
  }

  protected async reload(): Promise<SupplierDocumentResponse[] | null> {
    const generation = ++this.generation;
    if (this.load().state !== 'ready') this.load.set({ state: 'loading' });
    try {
      const answer = await firstValueFrom(this.api.listSupplierDocuments({ path: { id: this.supplier().id } }));
      if (generation === this.generation) this.load.set({ state: 'ready', items: answer.items });
      return answer.items;
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
      return null;
    }
  }

  /** "Abrir": the link on screen, or a fresh one when it is about to expire (15 minutes, ADR-0019). */
  protected async open(doc: SupplierDocumentResponse): Promise<void> {
    let link = doc.download;
    if (!link || linkExpired(link.expiresAt)) link = (await this.reload())?.find((item) => item.id === doc.id)?.download ?? null;
    if (link) window.open(link.url, '_blank', 'noopener');
  }

  protected add(): Promise<void> {
    return runFromTrigger(this.lock(), async () => {
      const s = this.supplier();
      const result = await firstValueFrom(
        this.dialog
          .open<DocumentDialog, DocumentDialogData, DocumentDialogResult>(DocumentDialog, {
            ...dialogSize('md'),
            data: { supplierId: s.id, version: s.version },
            autoFocus: 'first-tabbable'
          })
          .afterClosed()
      );
      if (!result) return;
      if (result === 'conflict') this.toast.error('partners.documents.conflict');
      else this.toast.success('partners.documents.saved');
      await this.refreshAll();
    });
  }

  protected async remove(doc: SupplierDocumentResponse): Promise<void> {
    const s = this.supplier();
    const done = await firstValueFrom(
      this.confirm.confirm({
        title: 'partners.documents.confirm.title',
        message: 'partners.documents.confirm.message',
        params: { name: doc.name },
        tone: 'warn',
        confirmLabel: 'partners.documents.confirm.confirm',
        icon: 'playlist_remove',
        reason: { label: 'partners.documents.confirm.reason', maxLength: REASON_LENGTH },
        action: (reason) =>
          firstValueFrom(
            this.api.removeSupplierDocument({ path: { id: s.id, docId: doc.id }, header: { 'If-Match': `"${s.version}"` } }, { reason })
          ),
        refresh: () => this.refreshAll()
      })
    );
    if (done) this.toast.success('partners.documents.removed');
    else await this.reload();
  }

  /** The documents and the supplier they belong to, both as stored. */
  private async refreshAll(): Promise<void> {
    await Promise.all([this.reload(), this.refreshSupplier()()]);
  }
}
