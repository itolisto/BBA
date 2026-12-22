import { ChangeDetectionStrategy, Component, ElementRef, inject, input, output, signal, viewChild } from '@angular/core';
import { MatIcon } from '@angular/material/icon';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { ButtonComponent } from './button';

let nextId = 0;

/**
 * Pick a file (components.md, "Form controls"): a drop zone with a button that opens the browser's picker, the chosen file's name,
 * and the refusal of a file of another type or above `maxBytes` said in words. The file is handed to the screen (`fileChange`), which
 * reads it; nothing is uploaded here. The native input is hidden but stays the one the button and the label open. With `multiple`
 * (slice 17-rest) several files are taken at once, each checked, and handed together (`filesChange`).
 */
@Component({
  selector: 'bba-file-upload',
  imports: [MatIcon, TranslatePipe, ButtonComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div
      class="zone"
      [class.over]="over()"
      [class.disabled]="disabled()"
      [attr.aria-disabled]="disabled() || null"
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
      <bba-button
        variant="outlined"
        size="sm"
        [label]="'ui.fileUpload.choose' | translate"
        [ariaLabel]="label()"
        [disabled]="disabled()"
        (clicked)="open()"
      />
      <input
        #input
        class="sr-only"
        type="file"
        tabindex="-1"
        [id]="inputId"
        [attr.accept]="accept()"
        [multiple]="multiple()"
        [disabled]="disabled()"
        (change)="picked($event)"
      />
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
    .zone.disabled {
      background: var(--bg-sunken);
      cursor: not-allowed;
    }
    .zone.disabled .text span {
      color: var(--text-muted);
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
  /** Several files at once (a picker's or a drop's), handed together through `filesChange`. */
  readonly multiple = input(false);
  /** No file can be picked or dropped (while the last one is being sent). */
  readonly disabled = input(false);
  readonly fileChange = output<File>();
  readonly filesChange = output<File[]>();

  protected readonly inputId = `bba-file-upload-${nextId++}`;
  protected readonly hintId = `${this.inputId}-hint`;
  protected readonly over = signal(false);
  protected readonly name = signal<string | null>(null);
  protected readonly refusal = signal<string | null>(null);
  private readonly input = viewChild.required<ElementRef<HTMLInputElement>>('input');
  private readonly translate = inject(TranslateService);

  protected maxSize(): string {
    return `${Math.round(this.maxBytes() / (1024 * 1024))} MB`;
  }

  protected open(): void {
    this.input().nativeElement.click();
  }

  protected dragOver(event: DragEvent): void {
    // Prevented even when disabled, or the browser would open a dropped file and leave the app.
    event.preventDefault();
    this.over.set(!this.disabled());
  }

  protected dropped(event: DragEvent): void {
    event.preventDefault();
    this.over.set(false);
    this.take(Array.from(event.dataTransfer?.files ?? []));
  }

  protected picked(event: Event): void {
    const target = event.target as HTMLInputElement;
    this.take(Array.from(target.files ?? []));
    // The same file picked again is a change too.
    target.value = '';
  }

  private take(picked: File[]): void {
    const files = this.multiple() ? picked : picked.slice(0, 1);
    if (files.length === 0 || this.disabled()) return;
    const extensions = this.extensions();
    for (const file of files) {
      const name = file.name.toLowerCase();
      if (extensions.length > 0 && !extensions.some((extension) => name.endsWith(extension))) {
        this.refusal.set('ui.fileUpload.wrongType');
        return;
      }
      if (file.size > this.maxBytes()) {
        this.refusal.set('ui.fileUpload.tooLarge');
        return;
      }
    }
    this.refusal.set(null);
    this.name.set(files.length === 1 ? files[0].name : this.translate.instant('ui.fileUpload.files', { count: files.length }));
    this.fileChange.emit(files[0]);
    this.filesChange.emit(files);
  }
}
