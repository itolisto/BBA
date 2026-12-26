import {
  type PendingKind,
  approvalLink,
  approvalLinkFor,
  batchLink,
  boardsLinks,
  controlCentreLink,
  incomeStatementLink,
  olderBatchesLink,
  openStatementsLink,
  othersWaiting,
  payablesLink,
  pendingLink,
  periodsLink,
  receivablesLink,
  shownLines,
  windowBatchesLink
} from './links';

describe('pendingLink (UC-REP-004 "The lines")', () => {
  const cases: [PendingKind, string, Record<string, string>][] = [
    ['SUPPLIER_VALIDATION', '/socios/proveedores/aprobaciones/por-revisar', {}],
    ['SUPPLIER_APPROVAL', '/socios/proveedores/aprobaciones/por-aprobar', {}],
    ['CUSTOMER_VALIDATION', '/socios/clientes/aprobaciones/por-revisar', {}],
    ['CUSTOMER_APPROVAL', '/socios/clientes/aprobaciones/por-aprobar', {}],
    ['PURCHASE_ORDER_REVIEW', '/compras/ordenes', { bandeja: 'revisar' }],
    ['PURCHASE_ORDER_AUTHORIZATION', '/compras/ordenes', { bandeja: 'autorizar' }],
    ['PURCHASE_ORDER_REVISION', '/compras/ordenes', { bandeja: 'revisiones' }],
    ['SUPPLIER_INVOICE_AUTHORIZATION', '/compras/facturas', { estado: 'PENDIENTE_AUTORIZACION' }],
    ['PAYMENT_APPROVAL', '/compras/pagos', { estado: 'PENDIENTE_APROBACION' }],
    ['SAT_PAYMENT_APPROVAL', '/compras/pagos-sat', { estado: 'PENDIENTE_APROBACION' }],
    ['CUSTOMER_REFUND_APPROVAL', '/ventas/reembolsos', { estado: 'PENDIENTE' }],
    ['IMPORT_CLOSE_APPROVAL', '/compras/importaciones', { estado: 'CIERRE_SOLICITADO' }],
    ['SUPPLIER_REGULARISATION_APPROVAL', '/compras/regularizaciones', { estado: 'PENDIENTE_APROBACION' }],
    ['EXPENSE_REPORT_APPROVAL', '/compras/liquidaciones', { estado: 'PENDIENTE_APROBACION' }],
    ['BUDGET_APPROVAL', '/reportes/presupuestos', { estado: 'EN_APROBACION' }],
    ['BUDGET_SEGMENT_APPROVAL', '/reportes/aprobacion-presupuestaria', { estado: 'EN_APROBACION' }],
    ['STOCK_TRANSFER_APPROVAL', '/inventario/traslados', { estado: 'PENDIENTE' }],
    ['FIXED_ASSET_MOVEMENT_APPROVAL', '/activos-fijos/movimientos', { estado: 'PENDIENTE' }],
    ['STOCK_ADJUSTMENT_APPROVAL', '/inventario/ajustes', { estado: 'PENDIENTE' }],
    ['PAYROLL_NOVELTIES_TO_VALIDATE', '/nomina/asistencia', {}],
    ['PAYROLL_RUN_REVIEW', '/nomina/planillas', { estado: 'EN_REVISION' }],
    ['PAYROLL_RUN_APPROVAL', '/nomina/planillas', { estado: 'VALIDADA' }],
    ['PAYROLL_CHANGE_APPROVAL', '/nomina/cambios', { estado: 'PENDIENTE' }],
    ['PAYROLL_LOT_TO_PAY', '/nomina/lotes', { estado: 'POR_PAGAR' }],
    ['PAYROLL_HELD_CASE', '/nomina/casos', {}],
    ['ASOC_CREDIT_APPROVAL', '/asociacion/autorizaciones', { tipo: 'CREDIT', decidir: 'si' }],
    ['ASOC_RELEASE_SIGNATURE', '/asociacion/autorizaciones', { tipo: 'RELEASE', decidir: 'si' }],
    ['ASOC_DISBURSEMENT_TO_RECORD', '/asociacion/desembolsos', {}],
    ['ASOC_LOT_TO_APPLY', '/asociacion/descuentos', { estado: 'ENVIADO' }],
    ['ASOC_LOT_CANCEL_APPROVAL', '/asociacion/descuentos', { cancelacion: 'si' }],
    ['ASOC_EXCEPTION_APPROVAL', '/asociacion/excepciones', { estado: 'PENDIENTE' }],
    ['CASH_CLOSE_REVIEW', '/ventas/caja/sesiones', { estado: 'EN_REVISION' }],
    ['BILLING_TO_REVIEW', '/ventas/facturacion-masiva', { vista: 'pre-facturas', estado: 'BORRADOR' }],
    ['PERIOD_CLOSE_DUE', '/contabilidad/periodos', {}],
    ['PERIOD_REOPEN_APPROVAL', '/contabilidad/periodos', {}],
    ['SALE_FEL_PENDING', '/ventas', { fel: 'PENDIENTE' }],
    ['SALE_VOID_PENDING', '/ventas', { fel: 'ANULACION_PENDIENTE' }],
    ['DTE_ALERTS', '/integraciones/dte-recibidos', {}],
    ['LOW_STOCK', '/inventario/existencias', { bajo: '1' }]
  ];

  it.each(cases)('%s opens its list with its filter', (kind, route, query) => {
    expect(pendingLink({ kind, since: null })).toEqual({ route, query });
  });

  it('opens the periods of the month to close (slice 13a)', () => {
    expect(pendingLink({ kind: 'PERIOD_CLOSE_DUE', since: '2026-12-01' })).toEqual({
      route: '/contabilidad/periodos',
      query: { anio: '2026' }
    });
  });

  it('opens the rejected sales from the first day of their 30 days', () => {
    expect(pendingLink({ kind: 'SALE_FEL_REJECTED', since: '2026-10-31' })).toEqual({
      route: '/ventas',
      query: { fel: 'RECHAZADO', desde: '2026-10-31' }
    });
  });

  it('links each DTE batch to its alerts and the older batches to the import list', () => {
    expect(batchLink({ id: 'b1' })).toEqual({ route: '/integraciones/dte-recibidos/b1', query: { alerta: 'si' } });
    expect(olderBatchesLink('2026-09-01')).toEqual({ route: '/integraciones/dte-recibidos', query: { hasta: '2026-08-31' } });
    expect(windowBatchesLink('2026-09-01')).toEqual({ route: '/integraciones/dte-recibidos', query: { desde: '2026-09-01' } });
  });
});

describe('the card "Por atender"', () => {
  it('shows only the lines with something to do', () => {
    const lines = [
      { kind: 'SUPPLIER_VALIDATION', count: 2 },
      { kind: 'SALE_FEL_PENDING', count: 0 }
    ];
    expect(shownLines(lines).map((line) => line.kind)).toEqual(['SUPPLIER_VALIDATION']);
    expect(shownLines([])).toEqual([]);
  });

  it('says how many wait for another person only when segregation keeps some from this one', () => {
    expect(othersWaiting({ count: 2, waiting: 3 })).toBe(1);
    expect(othersWaiting({ count: 3, waiting: 3 })).toBeNull();
    expect(othersWaiting({ count: 1, waiting: null })).toBeNull();
    expect(othersWaiting({ count: 0, waiting: 2 })).toBe(2);
  });
});

describe('the control centre and the tiles', () => {
  it('opens each subject’s approval list', () => {
    expect(approvalLink('SUPPLIER')).toEqual({ route: '/socios/proveedores/aprobaciones', query: {} });
    expect(approvalLink('CUSTOMER')).toEqual({ route: '/socios/clientes/aprobaciones', query: {} });
    expect(approvalLink('PURCHASE_ORDER')).toEqual({
      route: '/compras/ordenes',
      query: { estado: 'PENDIENTE_REVISION,PENDIENTE_AUTORIZACION' }
    });
    expect(approvalLink('PAYMENT')).toEqual({ route: '/compras/pagos', query: { estado: 'PENDIENTE_APROBACION' } });
    expect(approvalLink('SUPPLIER_REGULARISATION')).toEqual({
      route: '/compras/regularizaciones',
      query: { estado: 'PENDIENTE_APROBACION' }
    });
    expect(approvalLink('EXPENSE_REPORT')).toEqual({ route: '/compras/liquidaciones', query: { estado: 'PENDIENTE_APROBACION' } });
    expect(approvalLink('STOCK_TRANSFER')).toEqual({ route: '/inventario/traslados', query: { estado: 'PENDIENTE' } });
    expect(approvalLink('PERIOD_REOPEN')).toEqual({ route: '/contabilidad/periodos', query: {} });
    expect(approvalLink('FIXED_ASSET_MOVEMENT')).toEqual({ route: '/activos-fijos/movimientos', query: { estado: 'PENDIENTE' } });
    expect(approvalLink('CUSTOMER_NOTE')).toEqual({ route: '/ventas/notas-de-cargo-y-abono', query: { estado: 'PENDIENTE' } });
    expect(approvalLink('SALE_NOTE')).toEqual({ route: '/ventas/notas-de-credito-y-debito', query: { estado: 'PENDIENTE' } });
    expect(approvalLink('BUDGET')).toEqual({ route: '/reportes/presupuestos', query: { estado: 'EN_APROBACION' } });
    expect(approvalLink('BUDGET_SEGMENT')).toEqual({ route: '/reportes/aprobacion-presupuestaria', query: { estado: 'EN_APROBACION' } });
    expect(approvalLink('STOCK_ADJUSTMENT')).toEqual({ route: '/inventario/ajustes', query: { estado: 'PENDIENTE' } });
    expect(approvalLink('STORE_CREDIT_MATRIX')).toEqual({ route: '/ventas/descuentos-por-planilla', query: { vista: 'matriz' } });
    expect(approvalLink('PAYROLL')).toEqual({ route: '/nomina/autorizaciones', query: {} });
    expect(approvalLink('PAYROLL_CHANGE')).toEqual({ route: '/nomina/autorizaciones', query: {} });
    expect(approvalLink('PAYROLL_HELD_CASE')).toEqual({ route: '/nomina/casos', query: {} });
    expect(approvalLink('PAYROLL_FILE_CHANGE')).toEqual({ route: '/nomina/cambios', query: { estado: 'PENDIENTE' } });
    expect(approvalLink('ASOC_CREDIT')).toEqual({ route: '/asociacion/autorizaciones', query: { tipo: 'CREDIT' } });
    expect(approvalLink('ASOC_RELEASE')).toEqual({ route: '/asociacion/autorizaciones', query: { tipo: 'RELEASE' } });
    expect(approvalLink('ASOC_LOT_CANCEL')).toEqual({ route: '/asociacion/descuentos', query: { cancelacion: 'si' } });
    expect(openStatementsLink()).toEqual({ route: '/tesoreria/conciliacion', query: { estado: 'ABIERTO' } });
    expect(periodsLink(2026)).toEqual({ route: '/contabilidad/periodos', query: { anio: '2026' } });
  });

  it('opens the agings at the tile’s date, and today’s with none', () => {
    expect(receivablesLink('2026-11-30', '2026-11-30')).toEqual({ route: '/ventas/cuentas-por-cobrar', query: {} });
    expect(receivablesLink('2026-10-15', '2026-11-30')).toEqual({ route: '/ventas/cuentas-por-cobrar', query: { fecha: '2026-10-15' } });
    expect(payablesLink('2026-10-15', '2026-11-30')).toEqual({ route: '/compras/cuentas-por-pagar', query: { fecha: '2026-10-15' } });
  });

  it('opens the statements at the month of the date', () => {
    expect(incomeStatementLink(2026, null, '2026-03-15')).toEqual({
      route: '/reportes/estado-de-resultados',
      query: { anio: '2026', de: '1', a: '3' }
    });
    expect(incomeStatementLink(2026, 5, '2026-05-31').query).toEqual({ anio: '2026', de: '5', a: '5' });
  });

  it('opens the other boards with the period, and the control centre, from the home page', () => {
    expect(boardsLinks({ anio: '2026', mes: '3' }).map((board) => [board.id, board.route, board.query])).toEqual([
      ['control-panel', '/tableros/panel-de-control', { anio: '2026', mes: '3' }],
      ['board', '/tableros/junta-directiva', { anio: '2026', mes: '3' }],
      ['management', '/tableros/gerencia', { anio: '2026', mes: '3' }],
      ['business-lines', '/tableros/lineas-de-negocio', { anio: '2026', mes: '3' }]
    ]);
    expect(controlCentreLink()).toEqual({ route: '/reportes/centro-de-control', query: {} });
  });
});

describe('approvalLinkFor', () => {
  const only =
    (...codes: string[]) =>
    (code: string) =>
      codes.includes(code);

  it('opens the customers’ tray only for who may work it (UC-CLI-001 A5)', () => {
    const tray = { route: '/socios/clientes/aprobaciones', query: {} };
    expect(approvalLinkFor('CUSTOMER', only('customer.review'))).toEqual(tray);
    expect(approvalLinkFor('CUSTOMER', only('customer.approve'))).toEqual(tray);
    expect(approvalLinkFor('CUSTOMER', only('customer.create'))).toEqual(tray);
  });

  it('gives a customer.read holder the count with no link', () => {
    expect(approvalLinkFor('CUSTOMER', only('customer.read', 'report.read'))).toBeNull();
  });

  it('leaves every other subject as it was', () => {
    expect(approvalLinkFor('SUPPLIER', only())).toEqual(approvalLink('SUPPLIER'));
    expect(approvalLinkFor('PAYMENT', only())).toEqual(approvalLink('PAYMENT'));
  });
});
