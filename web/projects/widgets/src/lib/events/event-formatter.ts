import { Injectable, inject } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import {
  type ChangeRow,
  type DescribedEvent,
  type EventLabel,
  type EventOptions,
  type EventTranslator,
  describeChange,
  describeEvent,
  eventLabel,
  formatEventValue
} from './event-format';

/**
 * The one formatter of audit and history events (components.md, "Events"; UX-6): a Spanish label and formatted values for an action
 * code and its payload. A raw code the catalogue lacks is returned as stored and never goes through `translate`.
 */
@Injectable({ providedIn: 'root' })
export class EventFormatter {
  private readonly translate = inject(TranslateService);

  /** The catalogue's view of the translation service: a key exists when translating it gives something else than the key. */
  private readonly translator: EventTranslator = {
    has: (key) => (this.translate.instant(key) as string) !== key,
    text: (key, params) => this.translate.instant(key, params) as string
  };

  /** The action's Spanish name, with `known: false` and the stored code when the catalogue lacks it. */
  label(action: string, context?: string): EventLabel {
    return eventLabel(this.translator, action, context);
  }

  /** An event's label and the rows of its payload. */
  describe(event: { readonly action: string; readonly payload?: Record<string, unknown> | null }, options?: EventOptions): DescribedEvent {
    return describeEvent(this.translator, event, options);
  }

  /** The "Campo, Antes, Después" rows of a change. */
  change(before: unknown, after: unknown, options?: EventOptions): ChangeRow[] {
    return describeChange(this.translator, before, after, options);
  }

  /** One value formatted by its field's kind, or null when it must not be shown. */
  format(field: string, value: unknown, options?: EventOptions): string | null {
    return formatEventValue(this.translator, field, value, {}, options);
  }
}
