import { Injectable, inject, signal } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import type { DimensionValueResponse } from '@bba/api';
import { DimApi } from '@bba/api/dim';
import { errorKey, toApiError } from '@bba/core';
import { ConfirmDialogService, ToastService, dialogSize } from '@bba/ui';
import { firstValueFrom } from 'rxjs';
import type { DimensionKind, KindConfig } from './kinds';
import { ValueDialog, type ValueDialogData } from './value-dialog';

/** All the values of a kind, every page (a tenant has tens), in code order (UC-DIM-001). */
export async function loadAll(
  api: DimApi,
  kind: DimensionKind,
  query: { active?: boolean; q?: string; regionId?: string } = {}
): Promise<DimensionValueResponse[]> {
  const values: DimensionValueResponse[] = [];
  for (let page = 1; ; page++) {
    const answer = await firstValueFrom(api.listDimensionValues({ path: { kind }, query: { ...query, page, size: PAGE_SIZE } }));
    values.push(...answer.items);
    if (!answer.page.hasNext) return values;
  }
}

const PAGE_SIZE = 200;

/**
 * The actions on a value, the same on every tab (UC-DIM-002..004): the dialog to create or edit, inactivating after a
 * confirmation and reactivating at once, deleting after a confirmation. The dialog answers whether something changed, so the page
 * reloads; the other two take the page's read, `refresh`, and run it before the value's buttons unlock.
 */
@Injectable()
export class ValueActions {
  private readonly api = inject(DimApi);
  private readonly dialog = inject(MatDialog);
  private readonly confirm = inject(ConfirmDialogService);
  private readonly toast = inject(ToastService);

  /** The id of the value whose action is running, for its button's progress. */
  readonly busy = signal<string | null>(null);

  async edit(data: ValueDialogData): Promise<boolean> {
    const saved = await firstValueFrom(
      this.dialog.open<ValueDialog, ValueDialogData, DimensionValueResponse>(ValueDialog, { ...dialogSize('md'), data }).afterClosed()
    );
    if (!saved) return false;
    this.toast.success(`org.dim.kinds.${data.config.key}.${data.value ? 'saved' : 'created'}`, { code: saved.code, name: saved.name });
    return true;
  }

  async toggle(config: KindConfig, value: DimensionValueResponse, refresh: () => Promise<unknown>): Promise<void> {
    if (this.busy()) return;
    const params = { code: value.code, name: value.name };
    if (value.active) {
      const confirmed = await firstValueFrom(
        this.confirm.confirm({
          title: 'org.dim.deactivateConfirm.title',
          message: `org.dim.deactivateConfirm.messages.${config.key}`,
          params,
          tone: 'warn',
          confirmLabel: 'org.dim.deactivateConfirm.confirm',
          icon: 'block',
          action: () => this.api.updateDimensionValue({ path: { kind: config.kind, id: value.id } }, { active: false }),
          refresh
        })
      );
      if (confirmed) this.toast.success('org.dim.deactivated', params);
      return;
    }
    this.busy.set(value.id);
    try {
      await firstValueFrom(this.api.updateDimensionValue({ path: { kind: config.kind, id: value.id } }, { active: true }));
      this.toast.success('org.dim.reactivated', params);
      await refresh();
    } catch (error) {
      const failure = toApiError(error);
      this.toast.error(errorKey(failure.code), failure.params);
      if (failure.code === 'VERSION_CONFLICT') await refresh();
    } finally {
      this.busy.set(null);
    }
  }

  async remove(config: KindConfig, value: DimensionValueResponse, refresh: () => Promise<unknown>): Promise<void> {
    const params = { code: value.code, name: value.name };
    const confirmed = await firstValueFrom(
      this.confirm.confirm({
        title: 'org.dim.deleteConfirm.title',
        message: 'org.dim.deleteConfirm.message',
        warning: 'org.dim.deleteConfirm.warning',
        params,
        tone: 'warn',
        confirmLabel: 'org.dim.deleteConfirm.confirm',
        icon: 'close',
        action: () => this.api.deleteDimensionValue({ path: { kind: config.kind, id: value.id } }),
        refresh
      })
    );
    if (confirmed) this.toast.success('org.dim.deleted', params);
  }
}
