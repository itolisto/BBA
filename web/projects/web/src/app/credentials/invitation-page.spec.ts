import { HttpErrorResponse } from '@angular/common/http';
import { TestBed } from '@angular/core/testing';
import type { FormControl, FormGroup } from '@angular/forms';
import { Router, provideRouter } from '@angular/router';
import { AuthApi } from '@bba/api/auth';
import { SessionService } from '@bba/core';
import { provideTranslateService } from '@ngx-translate/core';
import { of, throwError } from 'rxjs';
import { InvitationPage } from './invitation-page';

interface Page {
  readonly form: FormGroup<{ password: FormControl<string>; repeat: FormControl<string> }>;
  step(): string;
  submit(): Promise<void>;
}

describe('InvitationPage (UC-AUTH-010)', () => {
  it('only signs in on the retry after an accepted invitation whose sign-in failed: the link is spent', async () => {
    const answer = { email: 'ana@example.test', tenant: { id: 'tenant-1', name: 'Empresa' } };
    const acceptInvitation = vi
      .fn()
      .mockReturnValueOnce(of({ ...answer, status: 'NEW_PASSWORD_REQUIRED' }))
      .mockReturnValueOnce(of({ ...answer, status: 'ACCEPTED' }));
    const signIn = vi
      .fn()
      .mockReturnValueOnce(throwError(() => new HttpErrorResponse({ status: 0 })))
      .mockReturnValueOnce(of({ status: 'SIGNED_IN' }));
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideTranslateService(),
        { provide: AuthApi, useValue: { acceptInvitation } },
        { provide: SessionService, useValue: { signIn } }
      ]
    });
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    window.history.replaceState(null, '', '#t=token');
    const fixture = TestBed.createComponent(InvitationPage);
    fixture.detectChanges();
    await fixture.whenStable();
    const page = fixture.componentInstance as unknown as Page;
    const password = 'a passphrase of its own';

    page.form.setValue({ password, repeat: password });
    await page.submit();
    // The password exists now, so the page asks for it rather than to create it.
    expect(page.step()).toBe('current');
    expect(navigate).not.toHaveBeenCalled();

    page.form.controls.password.setValue(password);
    await page.submit();

    // The link's check and one acceptance, never a second one.
    expect(acceptInvitation).toHaveBeenCalledTimes(2);
    expect(signIn).toHaveBeenCalledTimes(2);
    expect(signIn).toHaveBeenLastCalledWith({ email: answer.email, password, tenantId: answer.tenant.id });
    expect(navigate).toHaveBeenCalledWith('/');
  });
});
