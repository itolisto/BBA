import { describe, expect, it } from 'vitest';
import catalogue from '../i18n/es.json';
import { lowerFirst, permissionPhrase } from './permission-labels';

const labels = catalogue.auth as unknown as { resources: Record<string, string>; actions: Record<string, string> };
const lookup = { resource: (code: string) => labels.resources[code], action: (code: string) => labels.actions[code] };

describe('permission phrases (AUTH-02)', () => {
  it('writes the verb first and the resource in lower case', () => {
    expect(permissionPhrase('stock_adjustment.approve', lookup)).toBe('Aprobar ajustes de inventario');
    expect(permissionPhrase('supplier.review', lookup)).toBe('Revisar proveedores');
  });

  it('keeps an acronym as it is', () => {
    expect(lowerFirst('DTE recibidos (SAT)')).toBe('DTE recibidos (SAT)');
    expect(permissionPhrase('dte_import.read', lookup)).toBe('Ver DTE recibidos (SAT)');
  });

  it('puts the resource in brackets after a verb that already holds its object', () => {
    expect(permissionPhrase('fixed_asset.move', lookup)).toBe('Solicitar y autorizar movimientos (activos fijos)');
    expect(permissionPhrase('payroll.attendance', lookup)).toBe('Registrar asistencia (planilla)');
  });

  it('answers nothing for a code it has no words for', () => {
    expect(permissionPhrase('widget.approve', lookup)).toBeNull();
    expect(permissionPhrase('odd', lookup)).toBeNull();
  });
});
