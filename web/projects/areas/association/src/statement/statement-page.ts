import { ChangeDetectionStrategy, Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormControl } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import type { StatementResponse } from '@bba/api';
import { AsoApi } from '@bba/api/aso';
import { type ApiError, FileDownload, OriginNav, errorKey, toApiError } from '@bba/core';
import {
  BannerComponent,
  ButtonComponent,
  DateInputComponent,
  EmptyStateComponent,
  ErrorStateComponent,
  PrintHeaderComponent,
  ReasonComponent,
  SpinnerComponent,
  formatDate,
  todayInGuatemala
} from '@bba/ui';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { MemberPicker } from '../savings/member-picker';
import { StatementPhone } from './statement-phone';
import { STATEMENT_FIRST_DATE, copyFallbackName, copyPath, statementDate } from './statement-rules';
import { StatementView } from './statement-view';

type Load = { state: 'loading' } | { state: 'error'; error: ApiError } | { state: 'ready'; statement: StatementResponse };

const HTML = 'text/html';

/**
 * "Estado de cuenta" (UC-ASO-083, 084; BR-ASO-030, BR-ASO-034) and, on its second route, "Consulta móvil del socio": a member's
 * statement as at a date, chosen by the member (`/estado-de-cuenta/:id`) and the date (`?fecha=`), shown as a page that prints
 * ("Imprimir / PDF" is the browser's print, ADR-0024) or, on the phone route, in a 430 px layout of the same data. "Descargar copia"
 * saves the statement's self-contained HTML (the server renders it, writes one log row and one audit event). Staff make both; there
 * is no member sign-in and no link sent to a member.
 */
@Component({
  selector: 'bba-statement-page',
  imports: [
    BannerComponent,
    ButtonComponent,
    DateInputComponent,
    EmptyStateComponent,
    ErrorStateComponent,
    MemberPicker,
    PrintHeaderComponent,
    ReasonComponent,
    RouterLink,
    SpinnerComponent,
    StatementPhone,
    StatementView,
    TranslatePipe
  ],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <bba-print-header
      [title]="(phone() ? 'association.statement.phone.title' : 'association.statement.title') | translate"
      [subtitle]="(phone() ? 'association.statement.phone.subtitle' : 'association.statement.subtitle') | translate"
      [label]="'association.documents.print' | translate"
      [printTitle]="'association.statement.document' | translate"
      [cut]="cut()"
      [printable]="statement() !== null"
    >
      @if (statement() === null) {
        <bba-reason actions data-testid="statement-reason" text="association.statement.pickReason" />
      }
      <bba-button
        actions
        variant="outlined"
        icon="download"
        data-testid="copy"
        [label]="'association.statement.copy' | translate"
        [loading]="copying()"
        [disabled]="statement() === null"
        (clicked)="download()"
      />
    </bba-print-header>

    <p class="twin no-print" data-testid="statement-twin">
      <span class="text-secondary">{{ (phone() ? 'association.statement.phone.when' : 'association.statement.when') | translate }}</span>
      <a
        class="link"
        data-testid="statement-twin-link"
        [routerLink]="[twinBase(), ...(id() ? [id()] : [])]"
        [queryParams]="{ fecha: fecha() ?? null }"
        [state]="origin.from()"
        >{{ (phone() ? 'association.statement.phone.toStatement' : 'association.statement.toPhone') | translate }}</a
      >
    </p>

    <section class="filters no-print" [attr.aria-label]="'association.statement.filters' | translate">
      <div class="member" data-testid="member-picker">
        <bba-member-picker
          [label]="'association.statement.member.pick' | translate"
          [control]="memberControl"
          [preselected]="id() ?? null"
          [anyStatus]="true"
        />
      </div>
      <bba-date-input
        class="date"
        name="fecha"
        data-testid="statement-date"
        [label]="'association.statement.date' | translate"
        [hint]="'association.statement.dateHint' | translate"
        [min]="firstDate"
        [max]="today"
        [control]="dateControl"
      />
    </section>

    @if (failure(); as failure) {
      <bba-banner class="no-print" tone="danger" data-testid="copy-failed">{{ failure.key | translate: failure.params }}</bba-banner>
    }

    @if (!id()) {
      <bba-empty-state
        class="no-print"
        icon="description"
        data-testid="statement-pick"
        [title]="'association.statement.pickTitle' | translate"
        [body]="'association.statement.pickBody' | translate"
      />
    } @else {
      @switch (load().state) {
        @case ('loading') {
          <bba-spinner class="no-print" [label]="'association.statement.loading' | translate" />
        }
        @case ('error') {
          <bba-error-state class="no-print" [error]="errorOf()!" (retry)="reload()" />
        }
        @default {
          @if (statement(); as statement) {
            @if (phone()) {
              <bba-statement-phone [statement]="statement" />
            } @else {
              <bba-statement-view [statement]="statement" />
            }
          }
        }
      }
    }
  `,
  styles: `
    @use 'breakpoints' as bp;
    :host {
      display: flex;
      flex-direction: column;
      gap: var(--space-4);
    }
    .twin {
      display: flex;
      flex-wrap: wrap;
      gap: var(--space-2);
      margin: 0;
    }
    .filters {
      display: flex;
      flex-wrap: wrap;
      align-items: flex-start;
      gap: var(--space-4);
    }
    .member {
      flex: 1 1 18rem;
    }
    .date {
      flex: 0 0 14rem;
      @include bp.down(xs) {
        flex: 1 1 100%;
      }
    }
  `
})
export class StatementPage {
  /** The member, from the address; none shows the picker alone. */
  readonly id = input<string | undefined>();
  readonly fecha = input<string | undefined>();
  /** Route data: `'phone'` on "Consulta móvil del socio". */
  readonly layout = input<string | undefined>();

  private readonly api = inject(AsoApi);
  private readonly router = inject(Router);
  private readonly files = inject(FileDownload);
  protected readonly origin = inject(OriginNav);

  protected readonly today = todayInGuatemala();
  protected readonly firstDate = STATEMENT_FIRST_DATE;
  protected readonly memberControl = new FormControl<string | null>(null);
  protected readonly dateControl = new FormControl(this.today, { nonNullable: true });
  protected readonly load = signal<Load>({ state: 'loading' });
  protected readonly copying = signal(false);
  protected readonly failure = signal<{ key: string; params: Record<string, unknown> } | null>(null);
  private generation = 0;

  protected readonly phone = computed(() => this.layout() === 'phone');
  /** The other of the two pages (UX-36): the phone view from the statement and the statement from the phone view. */
  protected readonly twinBase = computed(() => (this.phone() ? '/asociacion/estado-de-cuenta' : '/asociacion/consulta-movil'));
  protected readonly date = computed(() => statementDate(this.fecha()));
  protected readonly statement = computed(() => {
    const load = this.load();
    return load.state === 'ready' ? load.statement : null;
  });
  protected readonly errorOf = computed(() => {
    const load = this.load();
    return load.state === 'error' ? load.error : null;
  });
  /** The printed heading's second line: the member and the date the figures are as at. */
  protected readonly cut = computed(() => {
    const statement = this.statement();
    return statement ? `${statement.member.name} · ${statement.member.number} · ${formatDate(statement.asOf)}` : '';
  });

  constructor() {
    effect(() => {
      this.id();
      this.date();
      untracked(() => void this.reload());
    });
    effect(() => {
      const id = this.id() ?? null;
      const date = this.date() ?? this.today;
      untracked(() => {
        if (this.memberControl.value !== id) this.memberControl.setValue(id, { emitEvent: false });
        if (this.dateControl.value !== date) this.dateControl.setValue(date, { emitEvent: false });
      });
    });
    this.memberControl.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => {
      if (value && value !== this.id()) this.go(value, this.date());
    });
    this.dateControl.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => {
      const chosen = statementDate(value, this.today);
      if (chosen && chosen !== (this.date() ?? this.today) && this.id()) this.go(this.id()!, chosen === this.today ? null : chosen);
    });
  }

  private go(id: string, date: string | null): void {
    const base = this.phone() ? '/asociacion/consulta-movil' : '/asociacion/estado-de-cuenta';
    void this.router.navigate([base, id], { queryParams: { fecha: date } });
  }

  protected async reload(): Promise<void> {
    const generation = ++this.generation;
    this.failure.set(null);
    const id = this.id();
    if (!id) {
      this.load.set({ state: 'loading' });
      return;
    }
    this.load.set({ state: 'loading' });
    try {
      const statement = await firstValueFrom(
        this.api.getAssociationMemberStatement({ path: { id }, query: this.date() ? { date: this.date()! } : {} })
      );
      if (generation === this.generation) this.load.set({ state: 'ready', statement });
    } catch (error) {
      if (generation === this.generation) this.load.set({ state: 'error', error: toApiError(error) });
    }
  }

  /** The self-contained copy (UC-ASO-084): the same date as the screen; the server names the file and audits the download. */
  protected async download(): Promise<void> {
    const statement = this.statement();
    if (!statement || this.copying()) return;
    this.copying.set(true);
    this.failure.set(null);
    try {
      await this.files.get(
        copyPath(statement.member.id),
        { date: statement.asOf },
        HTML,
        copyFallbackName(statement.member.number, statement.asOf)
      );
    } catch (error) {
      const failure = toApiError(error);
      this.failure.set({ key: errorKey(failure.code), params: failure.params });
    } finally {
      this.copying.set(false);
    }
  }
}
