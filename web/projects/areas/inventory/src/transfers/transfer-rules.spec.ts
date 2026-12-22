import { describe, expect, it } from 'vitest';
import { MAX_LINES, linesSummary, repeatedProducts, transferBody, transferTimeline } from './transfer-rules';

describe('transfer rules (UC-INV-009, BR-INV-043)', () => {
  it('takes at most 100 lines', () => {
    expect(MAX_LINES).toBe(100);
  });

  it('builds the body from the branches and the lines in order', () => {
    expect(
      transferBody({ originBranchId: 'b1', destinationBranchId: 'b2' }, [
        { productId: 'p1', quantity: 6000 },
        { productId: 'p2', quantity: 2500 }
      ])
    ).toEqual({
      originBranchId: 'b1',
      destinationBranchId: 'b2',
      lines: [
        { productId: 'p1', quantity: 6000 },
        { productId: 'p2', quantity: 2500 }
      ]
    });
  });

  it('finds a product chosen again on a later line', () => {
    expect([...repeatedProducts(['a', 'b', 'a', null, 'b', 'a'])]).toEqual([2, 4, 5]);
    expect(repeatedProducts([null, null]).size).toBe(0);
  });

  it('names the first five lines and counts the rest', () => {
    const lines = Array.from({ length: 7 }, (_, i) => ({ text: `L${i + 1}` }));
    expect(linesSummary(lines, (n) => `y ${n} más`)).toBe('L1; L2; L3; L4; L5; y 2 más');
    expect(linesSummary(lines.slice(0, 2), (n) => `y ${n} más`)).toBe('L1; L2');
  });

  const texts = {
    requested: 'Solicitud',
    approval: 'Autorización',
    by: (name: string | null | undefined, at: string | null | undefined) => `${name ?? '?'} ${at ?? ''}`.trim(),
    waiting: 'Pendiente'
  };

  it('shows the round: waiting, approved, rejected', () => {
    const base = { requestedBy: { name: 'Ana' }, createdAt: '2026-12-21T10:00:00Z' };
    const open = transferTimeline({ ...base, round: { status: 'OPEN', steps: [] } }, texts);
    expect(open.map((s) => s.state)).toEqual(['done', 'current']);
    const approved = transferTimeline(
      {
        ...base,
        round: {
          status: 'APPROVED',
          steps: [
            { kind: 'SUBMIT', actor: { name: 'Ana' }, at: 't1' },
            { kind: 'APPROVE', actor: { name: 'Beto' }, at: 't2' }
          ]
        }
      },
      texts
    );
    expect(approved[1]).toMatchObject({ state: 'done', detail: 'Beto t2' });
    const rejected = transferTimeline(
      {
        ...base,
        rejectionReason: 'Sin transporte',
        round: { status: 'REJECTED', steps: [{ kind: 'REJECT', actor: { name: 'Beto' }, at: 't3', reason: 'Sin transporte' }] }
      },
      texts
    );
    expect(rejected[1]).toMatchObject({ state: 'rejected', note: 'Sin transporte' });
  });
});
