import { Injectable } from '@angular/core';
import { FormControl, FormGroupDirective, NgForm } from '@angular/forms';
import { ErrorStateMatcher } from '@angular/material/core';

/**
 * When the error of a field on an entry page shows (the pages framed by `bba-auth-card`): once the form was submitted, or once the
 * person typed in the field and left it. Material's default (`invalid && (touched || submitted)`) marks an empty field as touched
 * the moment focus passes through it, so the autofocused email field showed "required" when the person only clicked the link to the
 * other entry page. `AuthCardComponent` provides it to the fields inside the card.
 */
@Injectable()
export class ShowOnSubmitOrEditErrorStateMatcher extends ErrorStateMatcher {
  override isErrorState(control: FormControl | null, form: FormGroupDirective | NgForm | null): boolean {
    return !!control && control.invalid && (!!form?.submitted || (control.touched && control.dirty));
  }
}
