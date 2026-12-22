import catalogue from '../../../i18n/es.json';
import { EVENT_ACTIONS } from './event-actions';
import { type EventTranslator, describeChange, describeEvent, eventLabel, formatEventValue } from './event-format';

// The real Spanish catalogue behind the pure functions: what a person would read.
// Like ngx-translate: a key's parts may be nested objects or the dotted name of a flat key (`bank_account.create`).
const resolve = (node: unknown, parts: string[]): string | undefined => {
  if (typeof node === 'string') return parts.length === 0 ? node : undefined;
  if (!node || typeof node !== 'object') return undefined;
  const map = node as Record<string, unknown>;
  for (let take = 1; take <= parts.length; take++) {
    const name = parts.slice(0, take).join('.');
    if (name in map) {
      const found = resolve(map[name], parts.slice(take));
      if (found !== undefined) return found;
    }
  }
  return undefined;
};
const lookup = (key: string): string | undefined => resolve(catalogue, key.split('.'));
const asked: string[] = [];
const t: EventTranslator = {
  has: (key) => lookup(key) !== undefined,
  text: (key, params) => {
    asked.push(key);
    return (lookup(key) ?? key).replace(/{{(\w+)}}/g, (_, name: string) => String(params?.[name] ?? ''));
  }
};
const UUID = '0193d0a0-5a00-7a10-8c01-000000000502';

describe('the catalogue (dynamic keys escape i18n:check)', () => {
  it('names every action the audit lists', () => {
    expect(EVENT_ACTIONS.length).toBeGreaterThan(300);
    expect(EVENT_ACTIONS.filter((code) => !t.has(`widgets.event.action.${code}`))).toEqual([]);
  });

  it('names the fields the audit log has always named', () => {
    for (const field of ['batch', 'position', 'invoice', 'previousInvoice', 'mode', 'vat', 'fileVat', 'vatDiffers', 'fileName', 'state']) {
      expect(t.has(`widgets.event.field.${field}`), field).toBe(true);
    }
  });
});

describe('the price, light-rule, segment-rate and asset-movement histories (UX final pass)', () => {
  it('shows a start date as a date and the segment and its rate in words', () => {
    expect(formatEventValue(t, 'effectiveFrom', '2026-12-16')).toBe('16/12/2026');
    expect(formatEventValue(t, 'segment', 'EMPLEADO')).toBe('Empleado');
    expect(formatEventValue(t, 'rateBp', 850)).toBe('8.50 %');
    expect(formatEventValue(t, 'costSource', 'LAST_PURCHASE')).toBe('Última compra');
  });

  it('names the fields of a price change and of an asset sale, with their amounts in money', () => {
    const rows = describeEvent(t, {
      action: 'fixed_asset_movement.apply',
      payload: {
        assetCode: 'AF-2026-000002',
        cost: 150000,
        accumulated: 50000,
        bookValue: 100000,
        saleNumber: 'VTA-2026-000001',
        unitPrice: 120000
      }
    }).rows;
    expect(rows.map((row) => row.label)).toEqual([
      'Activo',
      'Costo',
      'Depreciación acumulada',
      'Valor en libros',
      'Venta',
      'Precio unitario'
    ]);
    expect(rows.find((row) => row.field === 'bookValue')?.value).toBe('Q 1,000.00');
  });
});

describe('the label of an event (UX-6)', () => {
  it('names a known action in Spanish', () => {
    expect(eventLabel(t, 'period.close')).toEqual({ text: 'Período cerrado', known: true });
  });

  it("prefers the screen's own wording for the same action", () => {
    expect(eventLabel(t, 'association_loan.quote', 'loan').text).toBe('Cotización guardada');
    expect(eventLabel(t, 'association_loan.quote').known).toBe(true);
  });

  it('returns an unknown code as stored and never asks the translation for it', () => {
    asked.length = 0;
    expect(eventLabel(t, 'modulo.nuevo')).toEqual({ text: 'modulo.nuevo', known: false });
    expect(asked).toEqual([]);
  });
});

describe('a value by its field kind', () => {
  it('shows money from cents, es-GT, with the sign as text', () => {
    expect(formatEventValue(t, 'amount', 123456)).toBe('Q 1,234.56');
    expect(formatEventValue(t, 'difference', -2500)).toBe('-Q 25.00');
    expect(formatEventValue(t, 'total', 0)).toBe('Q 0.00');
  });

  it('shows a day as DD/MM/YYYY, an instant with its time, basis points as a percent', () => {
    expect(formatEventValue(t, 'dueDate', '2026-03-05')).toBe('05/03/2026');
    expect(formatEventValue(t, 'cancelledAt', '2026-03-05T15:04:00Z')).toBe('05/03/2026 09:04');
    expect(formatEventValue(t, 'rateBps', 850)).toBe('8.50 %');
    expect(formatEventValue(t, 'generalRateBp', 1200)).toBe('12.00 %');
  });

  it('shows a month as MM/YYYY', () => {
    expect(formatEventValue(t, 'month', '2026-12')).toBe('12/2026');
  });

  it('shows booleans as Sí and No, and an array as a count', () => {
    expect(formatEventValue(t, 'active', true)).toBe('Sí');
    expect(formatEventValue(t, 'budgetable', false)).toBe('No');
    expect(formatEventValue(t, 'permissions', ['a', 'b', 'c'])).toBe('3 elementos');
    expect(formatEventValue(t, 'permissions', ['a'])).toBe('1 elemento');
  });

  it('labels an enum, and shows an unlabelled value as stored without translating it', () => {
    expect(formatEventValue(t, 'status', 'EN_APROBACION')).toBe('En aprobación');
    asked.length = 0;
    expect(formatEventValue(t, 'status', 'ESTADO_NUEVO')).toBe('ESTADO_NUEVO');
    expect(asked).toEqual([]);
  });

  it('never shows an id, a payload object or an internal key', () => {
    expect(formatEventValue(t, 'branchId', UUID)).toBeNull();
    expect(formatEventValue(t, 'something', UUID)).toBeNull();
    expect(formatEventValue(t, 'detail', { a: 1 })).toBeNull();
    expect(formatEventValue(t, 'fileSha256', 'abc123')).toBeNull();
  });

  it("shows a person by name: the payload's own name, else the caller's lookup, else nothing", () => {
    expect(formatEventValue(t, 'custodianUserId', UUID, { custodianUserIdName: 'Ana Pérez' })).toBe('Ana Pérez');
    expect(formatEventValue(t, 'analystId', UUID, {}, { people: (id) => (id === UUID ? 'Luis Gómez' : null) })).toBe('Luis Gómez');
    expect(formatEventValue(t, 'analystId', UUID, {})).toBeNull();
  });

  it("keeps a business identifier that looks like a UUID (a DTE's authorization)", () => {
    expect(formatEventValue(t, 'uuid', 'a1b2c3d4-0000-4000-8000-0123456789ab')).toBe('a1b2c3d4-0000-4000-8000-0123456789ab');
  });

  it('marks an absent value empty and a null one with a dash', () => {
    expect(formatEventValue(t, 'amount', undefined)).toBe('');
    expect(formatEventValue(t, 'amount', null)).toBe('—');
  });
});

describe('the rows of an event', () => {
  it("describes the association loan's approval: Spanish names, formatted values, no raw keys", () => {
    const event = describeEvent(
      t,
      {
        action: 'association_loan.approve',
        payload: {
          folio: 'SC-2026-000001',
          member: '1042',
          contractNumber: 'CT-2026-000001',
          route: 'JUNTA',
          amount: 5000000,
          loanId: UUID,
          nested: { a: 1 }
        }
      },
      { context: 'loan' }
    );
    expect(event.label).toBe('Crédito aprobado');
    expect(event.rows.map((row) => [row.label, row.value])).toEqual([
      ['Folio', 'SC-2026-000001'],
      ['Asociado', '1042'],
      ['Contrato', 'CT-2026-000001'],
      ['Instancia', 'Junta'],
      ['Monto del préstamo', 'Q 50,000.00']
    ]);
  });

  it('names the fields an update changed', () => {
    const event = describeEvent(
      t,
      { action: 'association_loan.update', payload: { folio: 'SC-2026-000001', fields: ['amount', 'termMonths', 'inventado'] } },
      { context: 'loan' }
    );
    expect(event.rows.find((row) => row.field === 'fields')?.value).toBe('Monto del préstamo, Plazo (meses)');
  });

  it('leaves out a field the catalogue does not name, unless asked to show it as stored', () => {
    const payload = { folio: 'SC-1', campoNuevo: 'x' };
    expect(describeEvent(t, { action: 'association_loan.quote', payload }).rows.map((row) => row.field)).toEqual(['folio']);
    const raw = describeEvent(t, { action: 'association_loan.quote', payload }, { unknownFields: 'raw' }).rows;
    expect(raw.map((row) => [row.field, row.known])).toEqual([
      ['folio', true],
      ['campoNuevo', false]
    ]);
  });

  it('describes an event with no payload', () => {
    expect(describeEvent(t, { action: 'period.close' }).rows).toEqual([]);
  });
});

describe('the rows of a change (Campo, Antes, Después)', () => {
  it('formats both sides, keeps the fields that differ and drops ids', () => {
    const rows = describeChange(
      t,
      { name: 'Ventas', creditLimit: 100000, active: true, profileId: UUID, profile: 'Contador', code: '02' },
      { name: 'Ventas y mercadeo', creditLimit: 250000, active: false, profileId: UUID, profile: 'Contador', code: '02' }
    );
    expect(rows).toEqual([
      { field: 'name', label: 'Nombre', before: 'Ventas', after: 'Ventas y mercadeo', known: true },
      { field: 'creditLimit', label: 'Límite de crédito', before: 'Q 1,000.00', after: 'Q 2,500.00', known: true },
      { field: 'active', label: 'Activo', before: 'Sí', after: 'No', known: true }
    ]);
  });

  it('shows a field added or removed with an empty side, and a dash for null', () => {
    expect(describeChange(t, { phone: null }, { phone: '2222-3333' })).toEqual([
      { field: 'phone', label: 'Teléfono', before: '—', after: '2222-3333', known: true }
    ]);
    expect(describeChange(t, null, { email: 'a@b.gt' })).toEqual([
      { field: 'email', label: 'Correo', before: '', after: 'a@b.gt', known: true }
    ]);
  });

  it('prints no JSON for a nested value', () => {
    const rows = describeChange(t, { lines: [1, 2] }, { lines: [1, 2, 3] });
    expect(rows[0]).toMatchObject({ before: '2 elementos', after: '3 elementos' });
    expect(describeChange(t, { detail: { a: 1 } }, { detail: { a: 2 } }, { unknownFields: 'raw' })).toEqual([]);
  });
});
