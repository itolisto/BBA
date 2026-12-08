import { ChangeDetectionStrategy, Component } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * The landing after sign-in (ADR-0024, 1a): V231's splash `VISTAS.bbaHome` (L29280-29285), figure-free and dark in both themes,
 * beside the rail. The signature "Blue Business" in Open Sans 800, the image (the client's artwork, decorative), "BBA CORE" and
 * "Plataforma de gestión empresarial". No link and no figure: the work waiting is "Por atender", the figures "Inicio ejecutivo".
 * The splash's h1 is "BBA CORE", the product, as V231's `#titulo-portada`.
 */
@Component({
  selector: 'bba-splash-page',
  imports: [TranslatePipe],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <section class="splash" data-testid="splash" aria-labelledby="splash-title">
      <p class="signature">{{ 'web.splash.signature' | translate }}</p>
      <div class="core">
        <img class="image" src="/assets/splash-core.webp" alt="" width="830" height="510" />
        <h1 id="splash-title" class="title">BBA CORE<!-- design-audit-ignore: V231's splash title (ADR-0024) --></h1>
        <p class="subtitle">{{ 'web.splash.subtitle' | translate }}</p>
      </div>
      <span class="rule" aria-hidden="true"></span>
    </section>
  `,
  styles: `
    @use 'breakpoints' as bp;

    :host {
      display: block;
      min-height: 100%;
    }
    .splash {
      position: relative;
      isolation: isolate;
      display: flex;
      flex-direction: column;
      box-sizing: border-box;
      min-height: 100vh;
      padding: var(--space-10) var(--space-12) var(--space-12);
      overflow: hidden;
      background: radial-gradient(
        ellipse at 54% 43%,
        var(--splash-bg-1) 0%,
        var(--splash-bg-2) 39%,
        var(--splash-bg-3) 72%,
        var(--splash-bg-4) 100%
      );
      color: var(--splash-text);
      // Below md the shell's floating menu button sits at the top left: the signature starts under it.
      @include bp.down(sm) {
        padding-top: calc(var(--space-12) + var(--space-4));
      }
      @include bp.down(xs) {
        padding-inline: var(--space-4);
        padding-bottom: var(--space-8);
      }
    }
    // V231's dotted grid, faded at both ends of the diagonal.
    .splash::before {
      content: '';
      position: absolute;
      inset: 0;
      z-index: -1;
      background-image: radial-gradient(circle, color-mix(in srgb, var(--splash-dots) 19%, transparent) 1px, transparent 1px);
      background-size: var(--space-6) var(--space-6);
      mask-image: linear-gradient(123deg, transparent 4%, black 43%, black 63%, transparent 99%);
    }
    .signature {
      position: relative;
      display: flex;
      align-items: center;
      gap: var(--space-3);
      margin: 0;
      font-family: var(--font-display); // design-audit-ignore: the splash's signature, the display face's one other use (ADR-0024)
      font-size: var(--font-size-splash-signature);
      font-weight: var(--font-weight-extrabold);
      letter-spacing: var(--letter-spacing-splash);
      line-height: var(--line-height-tight);
      text-transform: uppercase;
      @include bp.down(xs) {
        font-size: var(--font-size-heading);
      }
    }
    // The amber slanted bar before the signature.
    .signature::before {
      content: '';
      flex: none;
      width: var(--space-6);
      height: var(--space-2);
      background: var(--splash-accent);
      box-shadow: var(--space-1) var(--space-2) 0 calc(var(--space-1) * -1) var(--splash-text-muted);
      transform: skewX(-20deg);
    }
    .core {
      display: flex;
      flex: 1;
      flex-direction: column;
      align-items: center;
      justify-content: center;
      gap: var(--space-3);
      text-align: center;
    }
    .image {
      width: min(71%, 35rem);
      max-height: 42vh;
      height: auto;
      object-fit: contain;
    }
    .title {
      margin: 0;
      color: var(--splash-text);
      font-size: var(--font-size-splash-title);
      font-weight: var(--font-weight-bold);
      letter-spacing: var(--letter-spacing-splash);
      line-height: var(--line-height-tight);
      @include bp.down(sm) {
        font-size: var(--font-size-display);
      }
    }
    .subtitle {
      margin: 0;
      color: var(--splash-text-muted);
      font-size: var(--font-size-subheading);
      letter-spacing: var(--letter-spacing-overline);
    }
    // The hairline at the foot, with its amber start.
    .rule {
      position: relative;
      display: block;
      height: 1px;
      margin-top: var(--space-8);
      background: linear-gradient(
        90deg,
        color-mix(in srgb, var(--splash-text-muted) 41%, transparent),
        color-mix(in srgb, var(--splash-text-muted) 11%, transparent)
      );
    }
    .rule::before {
      content: '';
      position: absolute;
      left: 0;
      top: 0;
      width: var(--space-8);
      height: 2px;
      background: var(--splash-accent);
    }
  `
})
export class SplashPage {}
