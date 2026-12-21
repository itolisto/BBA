import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { provideTranslateService } from '@ngx-translate/core';
import { AuthCardComponent } from './auth-card';
import { ShowOnSubmitOrEditErrorStateMatcher } from './entry-error-matcher';
import { FieldComponent } from './field';

describe('ShowOnSubmitOrEditErrorStateMatcher', () => {
  const matcher = new ShowOnSubmitOrEditErrorStateMatcher();
  const submitted = { submitted: true } as never;
  const unsubmitted = { submitted: false } as never;

  function control(options: { touched?: boolean; dirty?: boolean; value?: string } = {}): FormControl {
    const control = new FormControl(options.value ?? '', Validators.required);
    if (options.touched) control.markAsTouched();
    if (options.dirty) control.markAsDirty();
    return control;
  }

  it('shows nothing for an empty field that was only passed through', () => {
    expect(matcher.isErrorState(control({ touched: true }), unsubmitted)).toBe(false);
    expect(matcher.isErrorState(control({ touched: true }), null)).toBe(false);
  });

  it('shows the error of a field the person typed in and left', () => {
    expect(matcher.isErrorState(control({ touched: true, dirty: true }), unsubmitted)).toBe(true);
  });

  it('shows nothing while the person is still typing', () => {
    expect(matcher.isErrorState(control({ dirty: true }), unsubmitted)).toBe(false);
  });

  it('shows the error of an untouched, pristine field once the form was submitted', () => {
    expect(matcher.isErrorState(control(), submitted)).toBe(true);
  });

  it('shows nothing for a valid field, submitted or not', () => {
    expect(matcher.isErrorState(control({ value: 'x', touched: true, dirty: true }), submitted)).toBe(false);
  });

  it('shows nothing without a control', () => {
    expect(matcher.isErrorState(null, submitted)).toBe(false);
  });
});

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule, AuthCardComponent, FieldComponent],
  template: `
    <bba-auth-card title="Ingresar">
      <form [formGroup]="form" (ngSubmit)="submitted = true" novalidate>
        <bba-field label="Correo" [control]="form.controls.email" />
        <button type="submit">Entrar</button>
      </form>
    </bba-auth-card>
  `
})
class EntryHostComponent {
  submitted = false;
  readonly form = new FormGroup({ email: new FormControl('', { nonNullable: true, validators: [Validators.required] }) });
}

describe('an entry field inside bba-auth-card', () => {
  async function setup() {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(EntryHostComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    const root: HTMLElement = fixture.nativeElement;
    const input = root.querySelector('input') as HTMLInputElement;
    const hasError = () => root.querySelector('mat-error') !== null;
    return { fixture, root, input, hasError };
  }

  it('shows no error after the empty field was focused and left', async () => {
    const { fixture, input, hasError } = await setup();
    input.dispatchEvent(new Event('focus'));
    input.dispatchEvent(new Event('blur'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(fixture.componentInstance.form.controls.email.touched).toBe(true);
    expect(hasError()).toBe(false);
  });

  it('shows the error after a submit, even for a field left pristine', async () => {
    const { fixture, root, input, hasError } = await setup();
    input.dispatchEvent(new Event('blur'));
    await fixture.whenStable();
    expect(hasError()).toBe(false);
    (root.querySelector('button') as HTMLButtonElement).click();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(fixture.componentInstance.submitted).toBe(true);
    expect(hasError()).toBe(true);
  });

  it('shows the error once the person typed and left the field', async () => {
    const { fixture, input, hasError } = await setup();
    input.value = 'a';
    input.dispatchEvent(new Event('input'));
    input.value = '';
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(hasError()).toBe(true);
  });
});
