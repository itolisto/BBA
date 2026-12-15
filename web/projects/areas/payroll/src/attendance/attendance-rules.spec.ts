import {
  ATTENDANCE_LIMITS,
  attendanceRows,
  columnsOf,
  hhmm,
  hoursToThousandths,
  isoDate,
  markOf,
  periodDays,
  quantityFailure,
  requestBytes
} from './attendance-rules';

describe('attendance-rules (UC-PRL-011, UC-PRL-012)', () => {
  it('reads the columns by their Spanish or API names, and names the required ones missing', () => {
    expect(columnsOf(['Código empleado', 'Cliente', 'Contrato', 'Puesto', 'Fecha', 'Horas', 'Tipo', 'Estado']).missing).toEqual([]);
    expect(columnsOf(['employeeCode', 'date']).missing).toEqual([
      'customerCode',
      'contractReference',
      'postNumber',
      'hours',
      'kind',
      'status'
    ]);
  });

  it('reads dates, times and hours without a float', () => {
    expect(isoDate('2026-11-02')).toBe('2026-11-02');
    expect(isoDate('2/11/2026')).toBe('2026-11-02');
    expect(isoDate('31/11/2026')).toBeNull();
    expect(hhmm('6:00')).toBe('06:00');
    expect(hhmm('')).toBeNull();
    expect(hhmm('24:00')).toBeUndefined();
    expect(hoursToThousandths('24')).toBe(24_000);
    expect(hoursToThousandths('7,25')).toBe(7_250);
    expect(hoursToThousandths('0.1')).toBe(100);
    expect(hoursToThousandths('1.2345')).toBeNull();
  });

  it('turns the file into rows with their lines, and lists every cell it cannot read', () => {
    const header = ['codigo', 'cliente', 'contrato', 'puesto', 'fecha', 'entrada', 'salida', 'horas', 'tipo', 'estado', 'descanso'];
    const read = attendanceRows([
      header,
      ['G-1', 'CLI-1', 'CT-1', '1', '02/11/2026', '06:00', '06:00', '24', 'turno', 'presente', 'no'],
      ['', '', '', '', '', '', '', '', '', '', ''],
      ['G-1', 'CLI-1', 'CT-1', '2', '03/11/2026', '', '', '0', 'RELEVO', 'AUSENCIA', 'sí']
    ]);
    expect(read.problems).toEqual([]);
    expect(read.lines).toEqual([2, 4]);
    expect(read.rows[0]).toEqual({
      employeeCode: 'G-1',
      customerCode: 'CLI-1',
      contractReference: 'CT-1',
      postNumber: 1,
      date: '2026-11-02',
      start: '06:00',
      end: '06:00',
      hours: 24_000,
      kind: 'TURNO',
      status: 'PRESENTE',
      restDay: false
    });
    expect(read.rows[1].restDay).toBe(true);

    const bad = attendanceRows([header, ['G-1', 'CLI-1', '', '0', '2026-13-01', '6', '', 'x', 'OTRO', 'PRESENTE', 'quizá']]);
    expect(bad.rows).toEqual([]);
    expect(bad.problems.map((problem) => problem.column)).toEqual([
      'contractReference',
      'postNumber',
      'date',
      'start',
      'hours',
      'kind',
      'restDay'
    ]);
  });

  it('draws the matrix marks and a period’s days', () => {
    expect(markOf({ kind: 'TURNO', status: 'PRESENTE' })).toBe('T');
    expect(markOf({ kind: 'RELEVO', status: 'PRESENTE' })).toBe('R');
    expect(markOf({ kind: 'TURNO', status: 'AUSENCIA' })).toBe('A');
    expect(periodDays('2026-02-16', '2026-02-28')).toHaveLength(13);
  });

  it('keeps the bound of rows under the request’s bytes, even at the fields’ maximums with accents', () => {
    const widest = {
      employeeCode: 'Ñ'.repeat(20),
      customerCode: 'Ñ'.repeat(20),
      contractReference: 'Ñ'.repeat(40),
      postNumber: 9999,
      date: '2026-11-30',
      start: '23:59',
      end: '23:59',
      hours: 24_000,
      kind: 'RELEVO' as const,
      status: 'AUSENCIA' as const,
      restDay: false
    };
    const rows = Array.from({ length: ATTENDANCE_LIMITS.rows }, () => widest);
    expect(requestBytes('a'.repeat(ATTENDANCE_LIMITS.reason), rows)).toBeLessThanOrEqual(ATTENDANCE_LIMITS.bytes);
  });

  it('says the vacation maximum of an OUT_OF_RANGE that carries it', () => {
    const format = (value: number) => String(value / 1000);
    expect(quantityFailure('OUT_OF_RANGE', { maximum: 2500 }, format)).toEqual({
      key: 'payroll.attendance.noveltiesDialog.quantityMax',
      params: { maximum: '2.5' }
    });
    expect(quantityFailure('OUT_OF_RANGE', {}, format)).toBeNull();
    expect(quantityFailure('REQUIRED', { maximum: 1 }, format)).toBeNull();
  });
});
