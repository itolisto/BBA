import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import type { HeldCaseResponse } from '@bba/api';
import { PrlApi } from '@bba/api/prl';
import { ConfirmDialogService, type ConfirmOptions, ToastService } from '@bba/ui';
import { type Observable, defer, firstValueFrom } from 'rxjs';
import { HeldCaseActions } from './case-actions';

const held = (id: string) => ({ id, version: 1, employeeCode: 'EM-D01', runNumber: 'NOM-2026-000001' }) as HeldCaseResponse;

describe('HeldCaseActions release keys', () => {
  const sent: string[] = [];
  let answers: boolean[];

  beforeEach(() => {
    sent.length = 0;
    TestBed.configureTestingModule({
      providers: [
        {
          provide: PrlApi,
          useValue: {
            releasePayrollHeldCase: (params: { header: Record<string, string> }) =>
              defer(async () => {
                sent.push(params.header['Idempotency-Key']);
                if (!answers.shift()) throw new Error('lost answer');
              })
          }
        },
        // The confirmation runs the request and answers whether it succeeded.
        {
          provide: ConfirmDialogService,
          useValue: {
            confirm: (options: ConfirmOptions) =>
              defer(() =>
                firstValueFrom(options.action!('', null) as Observable<unknown>, { defaultValue: undefined }).then(
                  () => true,
                  () => false
                )
              )
          }
        },
        { provide: ToastService, useValue: { success: () => undefined } },
        { provide: MatDialog, useValue: {} }
      ]
    });
  });

  it('keeps one key per case until that case is released', async () => {
    const actions = TestBed.inject(HeldCaseActions);
    const refresh = () => Promise.resolve();
    answers = [false, true, true, true];

    await actions.release(held('a'), refresh); // lost
    await actions.release(held('b'), refresh); // another case, released
    await actions.release(held('a'), refresh); // the retry
    await actions.release(held('a'), refresh); // after its success

    const [first, other, retry, next] = sent;
    expect(other).not.toBe(first);
    expect(retry).toBe(first);
    expect(next).not.toBe(first);
  });
});
