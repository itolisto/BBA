import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  ElementRef,
  OnInit,
  afterNextRender,
  inject,
  input,
  model,
  viewChild
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl, ReactiveFormsModule } from '@angular/forms';
import { MatIconButton } from '@angular/material/button';
import { MatFormField, MatLabel, MatPrefix, MatSuffix } from '@angular/material/form-field';
import { MatIcon } from '@angular/material/icon';
import { MatInput } from '@angular/material/input';
import { TranslatePipe } from '@ngx-translate/core';
import { debounceTime, distinctUntilChanged } from 'rxjs';

/** Search box (components.md): debounced 300 ms, clearable, inside `role="search"`; the height of a select. */
@Component({
  selector: 'bba-search',
  imports: [ReactiveFormsModule, MatFormField, MatLabel, MatInput, MatIcon, MatPrefix, MatSuffix, MatIconButton, TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { role: 'search' },
  template: `
    <mat-form-field appearance="outline" subscriptSizing="dynamic">
      <mat-label>{{ label() }}</mat-label>
      <mat-icon matPrefix aria-hidden="true">search</mat-icon>
      <input #box matInput type="search" [formControl]="text" autocomplete="off" />
      @if (text.value) {
        <button matIconButton matSuffix type="button" [attr.aria-label]="'ui.search.clear' | translate" (click)="clear()">
          <mat-icon aria-hidden="true">close</mat-icon>
        </button>
      }
    </mat-form-field>
  `,
  styles: `
    // The box is as high as the selects beside it (the theme's control height): a compact override made it 8 px shorter in a filters
    // bar (UX audit, theme 11).
    :host {
      display: block;
    }
    mat-form-field {
      width: 100%;
    }
  `
})
export class SearchComponent implements OnInit {
  readonly label = input.required<string>();
  readonly value = model('');
  /** Puts the cursor in the box when the page opens ("Consultar partidas" arrives with the box ready). */
  readonly focus = input(false);
  private readonly box = viewChild<ElementRef<HTMLInputElement>>('box');
  protected readonly text = new FormControl('', { nonNullable: true });
  private readonly destroyRef = inject(DestroyRef);

  constructor() {
    afterNextRender(() => {
      if (this.focus()) this.box()?.nativeElement.focus();
    });
  }

  ngOnInit(): void {
    this.text.setValue(this.value(), { emitEvent: false });
    this.text.valueChanges
      .pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed(this.destroyRef))
      .subscribe((value) => this.value.set(value));
  }

  protected clear(): void {
    this.text.setValue('', { emitEvent: false });
    this.value.set('');
  }
}
