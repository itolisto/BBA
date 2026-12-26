import { goodsControls, readGoods } from './goods-question';

describe('the answers to "¿Qué pasó con la mercadería?" (BR-SAL-039)', () => {
  const controls = (outcome: string | null, reference: string) => {
    const goods = goodsControls({ onDestroy: () => () => undefined, destroyed: false });
    goods.outcome.setValue(outcome);
    goods.reference.setValue(reference);
    return goods;
  };

  it('reads an answer, the receipt trimmed', () => {
    expect(readGoods(controls('RECIBIDA', ' REC-1 '), true)).toEqual({ outcome: 'RECIBIDA', reference: 'REC-1' });
    expect(readGoods(controls('NO_SALIO', ''), false)).toEqual({ outcome: 'NO_SALIO', reference: '' });
  });

  it('marks what is missing or wrong on its control', () => {
    const none = controls(null, '');
    expect(readGoods(none, false)).toBeNull();
    expect(none.outcome.errors).toEqual({ required: true });
    expect(none.outcome.touched).toBe(true);

    const unnamed = controls('RECIBIDA', '  ');
    expect(readGoods(unnamed, true)).toBeNull();
    expect(unnamed.reference.errors).toEqual({ required: true });

    const short = controls('NO_SALIO', 'AB');
    expect(readGoods(short, false)).toBeNull();
    expect(short.reference.errors).toEqual({ minlength: { requiredLength: 3 } });
  });

  it('reads nothing while the customer still has units', () => {
    expect(readGoods(controls('CON_CLIENTE', 'REC-1'), false)).toBeNull();
  });
});
