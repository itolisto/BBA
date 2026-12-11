import { CliApi } from '@bba/api/cli';
import { SupApi } from '@bba/api/sup';
import type { SessionStore } from '@bba/core';
import type { ComboOption } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

/** The kinds of partner a journal entry names (BR-JRN-017; the employee since slice 14b stage 4). */
export type PartnerKind = 'CUSTOMER' | 'SUPPLIER' | 'EMPLOYEE';

const PAGE_SIZE = 200;
const PARTNER = /^(CUSTOMER|SUPPLIER|EMPLOYEE):([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i;

/** A partner choice's value, `KIND:id`, as the entry page and the register's filter keep it; null when it is not one. */
export function parsePartner(value: string | null | undefined): { kind: PartnerKind; id: string } | null {
  const match = PARTNER.exec(value ?? '');
  return match ? { kind: match[1].toUpperCase() as PartnerKind, id: match[2] } : null;
}

/**
 * The choices of a partner picker (slice 12e, V136's search by code, name or NIT): every supplier the person may read
 * (`supplier.read`), every customer (`customer.read`) and, since slice 14b stage 4, every employee (`employee.read`), by name, the
 * value `KIND:id`. A failure leaves what was read.
 */
export async function loadPartnerOptions(
  session: SessionStore,
  suppliers: SupApi,
  customers: CliApi,
  kindLabel: (kind: PartnerKind) => string
): Promise<ComboOption[]> {
  const options: ComboOption[] = [];
  const add = (kind: PartnerKind, items: readonly { id: string; code?: string | null; legalName: string; nit?: string | null }[]) => {
    for (const item of items) {
      options.push({
        value: `${kind}:${item.id}`,
        code: item.code ?? undefined,
        label: [item.legalName, item.nit, kindLabel(kind)].filter((part) => !!part).join(' · ')
      });
    }
  };
  try {
    if (session.can('supplier.read')) {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(suppliers.listSuppliers({ query: { page, size: PAGE_SIZE, sort: 'legalName' } }));
        add('SUPPLIER', answer.items);
        if (!answer.page.hasNext) break;
      }
    }
    if (session.can('customer.read')) {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(customers.listCustomers({ query: { page, size: PAGE_SIZE, sort: 'legalName' } }));
        add('CUSTOMER', answer.items);
        if (!answer.page.hasNext) break;
      }
    }
    if (session.can('employee.read')) {
      for (let page = 1; ; page++) {
        const answer = await firstValueFrom(suppliers.listEmployees({ query: { page, size: PAGE_SIZE, sort: 'name' } }));
        add(
          'EMPLOYEE',
          answer.items.map((item) => ({ id: item.id, code: item.code, legalName: item.name, nit: item.nit }))
        );
        if (!answer.page.hasNext) break;
      }
    }
  } catch {
    // The picker keeps what was read; the API still checks the partner (UC-JRN-001 E19, E20).
  }
  return options;
}
