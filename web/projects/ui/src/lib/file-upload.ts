import { ChangeDetectionStrategy, Component, ElementRef, input, output, signal, viewChild } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe } from '@ngx-translate/core';
import { ButtonComponent } from './button';

let nextId = 0;

/**
 * Pick a file (components.md, "Form controls"): a drop zone with a button that opens the browser's picker, the chosen file's name,
 * and the refusal of a file of another type or above `maxBytes` said in words. The file is handed to the screen (`fileChange`), which
 * reads it; nothing is uploaded here. The native input is hidden but stays the one the button and the label open.
 */
@Component({
  selector: 'bba-file-upload',
  imports: [MatIcon, TranslatePipe, ButtonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="zone"
      [class.over]="over()"
      (dragover)="dragOver($event)"
      (dragleave)="over.set(false)"
      (drop)="dropped($event)"
      [attr.aria-describedby]="hintId"
    >
      <mat-icon aria-hidden="true">upload</mat-icon>
      <div class="text">
        <span class="label">{{ label() }}</span>
        <span class="text-caption text-secondary" [id]="hintId">
          {{ name() ?? (hint() || ('ui.fileUpload.drop' | translate)) }}
        </span>
      </div>
      <bba-button variant="outlined" size="sm" [label]="'ui.fileUpload.choose' | translate" [ariaLabel]="label()" (clicked)="open()" />
      <input #input class="sr-only" type="file" tabindex="-1" [id]="inputId" [attr.accept]="accept()" (change)="picked($event)" />
    </div>
    @if (refusal(); as refusal) {
      <p class="form-error text-caption" role="alert">{{ refusal | translate: { size: maxSize() } }}</p>
    }
  `,
  styles: `
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-1);
    }
    .zone {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: var(--space-3);
      padding: var(--space-4);
      border: 1px dashed var(--border-control);
      border-radius: var(--radius-md);
      background: var(--bg-surface);
    }
    .zone.over {
      background: var(--bg-selected);
    }
    mat-icon {
      color: var(--text-muted);
      font-size: var(--icon-lg);
      width: var(--icon-lg);
      height: var(--icon-lg);
    }
    .text {
      display: flex;
      flex: 1 1 12rem;
      flex-direction: column;
      gap: var(--space-1);
      min-width: 0;
      overflow-wrap: anywhere;
    }
    .label {
      font-weight: var(--font-weight-semibold);
    }
    .form-error {
      margin: 0;
    }
  `
})
export class FileUploadComponent {
  readonly label = input.required<string>();
  readonly hint = input('');
  /** The types the browser's picker offers, as the `accept` attribute (`.csv,text/csv`). */
  readonly accept = input<string | null>(null);
  /** The extensions a dropped file must have (lowercase, with the dot); empty takes any. */
  readonly extensions = input<readonly string[]>([]);
  readonly maxBytes = input(5 * 1024 * 1024);
  readonly fileChange = output<File>();

  protected readonly inputId = `bba-file-upload-${nextId++}`;
  protected readonly hintId = `${this.inputId}-hint`;
  protected readonly over = signal(false);
  protected readonly name = signal<string | null>(null);
  protected readonly refusal = signal<string | null>(null);
  private readonly input = viewChild.required<ElementRef<HTMLInputElement>>('input');

  protected maxSize(): string {
    return `${Math.round(this.maxBytes() / (1024 * 1024))} MB`;
  }

  protected open(): void {
    this.input().nativeElement.click();
  }

  protected dragOver(event: DragEvent): void {
    event.preventDefault();
    this.over.set(true);
  }

  protected dropped(event: DragEvent): void {
    event.preventDefault();
    this.over.set(false);
    const file = event.dataTransfer?.files?.[0];
    if (file) this.take(file);
  }

  protected picked(event: Event): void {
    const target = event.target as HTMLInputElement;
    const file = target.files?.[0];
    if (file) this.take(file);
    // The same file picked again is a change too.
    target.value = '';
  }

  private take(file: File): void {
    const extensions = this.extensions();
    const name = file.name.toLowerCase();
    if (extensions.length > 0 && !extensions.some((extension) => name.endsWith(extension))) {
      this.refusal.set('ui.fileUpload.wrongType');
      return;
    }
    if (file.size > this.maxBytes()) {
      this.refusal.set('ui.fileUpload.tooLarge');
      return;
    }
    this.refusal.set(null);
    this.name.set(file.name);
    this.fileChange.emit(file);
  }
}
