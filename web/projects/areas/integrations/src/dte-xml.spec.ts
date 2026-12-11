import { lineCountOf, readDteXml, xmlCents, xmlLoadName, xmlRowRequest, xmlThousandths } from './dte-xml';

const TODAY = '2026-12-10';
const AUTHORIZATION = '0c3a5f2e-1b4d-4e6f-8a9b-1c2d3e4f5a6b';

interface ItemSpec {
  readonly kind?: string;
  readonly quantity?: string;
  readonly unit?: string;
  readonly description?: string;
  readonly total: string;
  readonly taxes?: readonly (readonly [string, string])[];
}

/** A FEL DTE as SAT's certifiers write it: the `dte:` prefix, values as attributes, items with their taxes. */
function fel(options: { items: readonly ItemSpec[]; total: string; receiver?: string; type?: string; doctype?: boolean }): string {
  const items = options.items
    .map(
      (item, index) => `
        <dte:Item BienOServicio="${item.kind ?? 'B'}" NumeroLinea="${index + 1}">
          <dte:Cantidad>${item.quantity ?? '1'}</dte:Cantidad>
          <dte:UnidadMedida>${item.unit ?? 'UNI'}</dte:UnidadMedida>
          <dte:Descripcion>${item.description ?? `Artículo ${index + 1}`}</dte:Descripcion>
          <dte:Impuestos>${(item.taxes ?? [])
            .map(
              ([name, amount]) =>
                `<dte:Impuesto><dte:NombreCorto>${name}</dte:NombreCorto><dte:MontoImpuesto>${amount}</dte:MontoImpuesto></dte:Impuesto>`
            )
            .join('')}</dte:Impuestos>
          <dte:Total>${item.total}</dte:Total>
        </dte:Item>`
    )
    .join('');
  return `<?xml version="1.0" encoding="UTF-8"?>${options.doctype ? '<!DOCTYPE x [<!ENTITY e "e">]>' : ''}
<dte:GTDocumento xmlns:dte="http://www.sat.gob.gt/dte/fel/0.2.0" Version="0.1">
  <dte:SAT ClaseDocumento="dte">
    <dte:DTE ID="DatosCertificados">
      <dte:DatosEmision ID="DatosEmision">
        <dte:DatosGenerales Tipo="${options.type ?? 'FACT'}" FechaHoraEmision="2026-11-05T10:15:00-06:00" CodigoMoneda="GTQ"/>
        <dte:Emisor NITEmisor="1234567K" NombreEmisor="Distribuidora Ñandú, S.A." CodigoEstablecimiento="1"/>
        <dte:Receptor IDReceptor="${options.receiver ?? '76543210'}" NombreReceptor="La empresa"/>
        <dte:Items>${items}
        </dte:Items>
        <dte:Totales><dte:GranTotal>${options.total}</dte:GranTotal></dte:Totales>
      </dte:DatosEmision>
      <dte:Certificacion>
        <dte:NumeroAutorizacion Serie="A1B2C3D4" Numero="123456789">${AUTHORIZATION}</dte:NumeroAutorizacion>
      </dte:Certificacion>
    </dte:DTE>
  </dte:SAT>
</dte:GTDocumento>`;
}

const THREE_LINES = [
  { quantity: '12', unit: 'CAJ', description: 'Aceite 1 L', total: '672.00', taxes: [['IVA', '72.000000']] as const },
  {
    quantity: '2.5',
    description: 'Diésel',
    total: '336.00',
    taxes: [
      ['IVA', '30.857143'],
      ['PETROLEO', '5.25']
    ] as const
  },
  {
    kind: 'S',
    description: 'Flete',
    total: '112.00',
    taxes: [
      ['IVA', '12.00'],
      ['TURISMO', '1.00']
    ] as const
  }
];

describe('the FEL XML reader (slice 17-rest, UC-INT-002 as revised)', () => {
  it('reads a namespaced DTE into a row with its receiver and its lines (BR-INT-009)', () => {
    const row = readDteXml(fel({ items: THREE_LINES, total: '1120.00' }), 'DTE-1.xml', 1, TODAY);
    expect(row.issues).toEqual([]);
    expect(row).toMatchObject({
      row: 1,
      file: 'DTE-1.xml',
      issuerNit: '1234567K',
      issuerName: 'Distribuidora Ñandú, S.A.',
      dteType: 'FACT',
      series: 'A1B2C3D4',
      number: '123456789',
      authorization: AUTHORIZATION,
      issueDate: '2026-11-05',
      satStatus: 'VIGENTE',
      currency: 'GTQ',
      total: 112000,
      vat: 11486,
      idp: 525,
      receiverNit: '76543210'
    });
    expect(row.lines).toEqual([
      { description: 'Aceite 1 L', unit: 'CAJ', kind: 'B', quantity: 12000, total: 67200, vat: 7200, idp: 0, otherTax: 0 },
      { description: 'Diésel', unit: 'UNI', kind: 'B', quantity: 2500, total: 33600, vat: 3086, idp: 525, otherTax: 0 },
      { description: 'Flete', unit: 'UNI', kind: 'S', quantity: 1000, total: 11200, vat: 1200, idp: 0, otherTax: 100 }
    ]);
    const request = xmlRowRequest(row);
    expect(request).toMatchObject({ issuerNit: '1234567K', total: 112000, receiverNit: '76543210', authorization: AUTHORIZATION });
    expect(request.lines).toHaveLength(3);
    expect(lineCountOf([row, row])).toBe(6);
  });

  it('takes lines one cent off the total and marks them two cents off (E6)', () => {
    expect(readDteXml(fel({ items: [{ total: '99.99' }], total: '100.00' }), 'a.xml', 1, TODAY).issues).toEqual([]);
    expect(readDteXml(fel({ items: [{ total: '99.98' }], total: '100.00' }), 'a.xml', 1, TODAY).issues).toEqual(['XML_LINES_MISMATCH']);
  });

  it('marks a file with no lines, more than 200, or a line that is not one', () => {
    expect(readDteXml(fel({ items: [], total: '100.00' }), 'a.xml', 1, TODAY).issues).toEqual(['XML_NO_LINES']);
    const many = Array.from({ length: 201 }, () => ({ total: '1.00' }));
    expect(readDteXml(fel({ items: many, total: '201.00' }), 'a.xml', 1, TODAY).issues).toEqual(['XML_TOO_MANY_LINES']);
    for (const item of [
      { kind: 'X', total: '1.00' },
      { quantity: '0', total: '1.00' },
      { quantity: 'dos', total: '1.00' },
      { description: ' ', total: '1.00' },
      { total: '1.00', taxes: [['IVA', '2.00']] as const }
    ]) {
      expect(readDteXml(fel({ items: [item], total: '1.00' }), 'a.xml', 1, TODAY).issues, JSON.stringify(item)).toContain('XML_LINE');
    }
  });

  it('refuses a document type or an entity, a file that is not FEL, and a receiver that is not a NIT', () => {
    expect(readDteXml(fel({ items: THREE_LINES, total: '1120.00', doctype: true }), 'a.xml', 2, TODAY)).toMatchObject({
      row: 2,
      issues: ['XML_DECLARATIONS'],
      lines: []
    });
    expect(readDteXml('<factura/>', 'a.xml', 1, TODAY).issues).toEqual(['XML_NOT_FEL']);
    expect(readDteXml('no es XML', 'a.xml', 1, TODAY).issues).toEqual(['XML_NOT_FEL']);
    expect(readDteXml(fel({ items: THREE_LINES, total: '1120.00', receiver: 'CF' }), 'a.xml', 1, TODAY).issues).toEqual(['XML_RECEIVER']);
  });

  it('checks the fields as a CSV row is checked', () => {
    expect(readDteXml(fel({ items: [{ total: '1.00' }], total: '1.00', type: 'NCRE' }), 'a.xml', 1, TODAY).dteType).toBe('NCRE');
    expect(readDteXml(fel({ items: [{ total: '0.00' }], total: '0.00' }), 'a.xml', 1, TODAY).issues).toContain('TOTAL');
    expect(readDteXml(fel({ items: [{ total: '1.00' }], total: '1.00' }), 'a.xml', 1, '2026-11-04').issues).toContain('DATE_AFTER');
  });

  it('converts amounts and quantities without a float, rounding half up', () => {
    expect(xmlCents('1120.50')).toBe(112050);
    expect(xmlCents('12.857142')).toBe(1286);
    expect(xmlCents('0.005')).toBe(1);
    expect(xmlCents('abc')).toBeUndefined();
    expect(xmlThousandths('2.5')).toBe(2500);
    expect(xmlThousandths('0.0004')).toBe(0);
    expect(xmlThousandths('0.3335')).toBe(334);
  });

  it('names a load by its first file', () => {
    expect(xmlLoadName(['DTE-1.xml'])).toBe('DTE-1.xml');
    expect(xmlLoadName(['DTE-1.xml', 'DTE-2.xml', 'DTE-3.xml'])).toBe('DTE-1.xml + 2 más');
  });
});
