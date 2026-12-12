import { describe, expect, it } from 'vitest';
import { dimensionQuery } from './dimension-filter';

const ID = '0193a5c2-8a00-7b10-9c01-0000000000a7';

describe('dimensionQuery', () => {
  it('gives the API its own names, only for the filters that are set', () => {
    expect(dimensionQuery({ region: null, sucursal: ID, centro: null, linea: null })).toEqual({ branchId: ID });
    expect(dimensionQuery({ region: ID, sucursal: null, centro: ID, linea: ID })).toEqual({
      regionId: ID,
      costCenterId: ID,
      businessLineId: ID
    });
  });

  it('leaves out a value that is not an id, so the API never refuses a link by hand', () => {
    expect(dimensionQuery({ region: 'no', sucursal: '', centro: null, linea: null })).toEqual({});
  });
});
