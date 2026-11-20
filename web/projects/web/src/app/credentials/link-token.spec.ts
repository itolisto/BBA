import { FormControl, FormGroup } from '@angular/forms';
import { passwordsMatch, readLinkToken } from './link-token';

describe('readLinkToken', () => {
  it('reads the token of the fragment', () => {
    expect(readLinkToken('#t=abc_DEF-123')).toBe('abc_DEF-123');
    expect(readLinkToken('#x=1&t=abc')).toBe('abc');
  });

  it('answers null without one', () => {
    expect(readLinkToken('')).toBeNull();
    expect(readLinkToken('#t=')).toBeNull();
    expect(readLinkToken('#token=abc')).toBeNull();
  });
});

describe('passwordsMatch', () => {
  it('puts mismatch on the second field only while they differ', () => {
    const form = new FormGroup(
      { password: new FormControl('una frase larga'), repeat: new FormControl('otra') },
      { validators: passwordsMatch('password', 'repeat') }
    );
    expect(form.controls.repeat.hasError('mismatch')).toBe(true);
    form.controls.repeat.setValue('una frase larga');
    expect(form.controls.repeat.hasError('mismatch')).toBe(false);
  });
});
