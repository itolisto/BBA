import { ChangeDetectionStrategy, Component, OnInit, inject, input, signal } from '@angular/core';
import type { FormControl } from '@angular/forms';
import { AsoApi } from '@bba/api/aso';
import { ComboboxComponent, type ComboOption } from '@bba/ui';
import { firstValueFrom } from 'rxjs';

/**
 * The choice of an active member for the savings screens: a type-ahead over the association's active members by name, number or
 * code, filtered by the server (the roster is long). [preselected] is the id the page names (`?socio=`), whose text shows once it
 * is read. The model is the member's id.
 */
@Component({
  selector: 'bba-member-picker',
  imports: [ComboboxComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-combobox
      name="memberId"
      [label]="label()"
      [control]="control()"
      [options]="options()"
      [serverFilter]="true"
      (searchChange)="search($event)"
    />
  `
})
export class MemberPicker implements OnInit {
  readonly label = input.required<string>();
  readonly control = input.required<FormControl<string | null>>();
  readonly preselected = input<string | null>(null);
  /** Offers the members of every status (a statement is read for a member who left too); by default only the active ones. */
  readonly anyStatus = input(false);

  private readonly api = inject(AsoApi);
  protected readonly options = signal<ComboOption[]>([]);
  private generation = 0;

  ngOnInit(): void {
    void this.start();
  }

  private async start(): Promise<void> {
    const id = this.preselected();
    if (id) {
      try {
        const member = await firstValueFrom(this.api.getAssociationMember({ path: { id } }));
        this.options.set([{ value: member.id, label: member.name, code: member.number }]);
      } catch {
        // A member that cannot be read is not preselected: the list below still lets the person choose.
      }
    }
    await this.search('');
  }

  protected async search(q: string): Promise<void> {
    const generation = ++this.generation;
    try {
      const page = await firstValueFrom(
        this.api.listAssociationMembers({
          query: {
            ...(q.trim() ? { q: q.trim() } : {}),
            ...(this.anyStatus() ? {} : { status: ['ACTIVO' as const] }),
            sort: 'name',
            size: 30
          }
        })
      );
      if (generation !== this.generation) return;
      const found = page.items.map((member) => ({ value: member.id, label: member.name, code: member.number }));
      const chosen = this.control().value;
      const kept = chosen ? this.options().filter((option) => option.value === chosen && !found.some((item) => item.value === chosen)) : [];
      this.options.set([...kept, ...found]);
    } catch {
      // The list stays as it was; the form's own submit reports a real failure.
    }
  }
}
