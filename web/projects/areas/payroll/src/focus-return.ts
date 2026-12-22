/**
 * Keeps the keyboard's place around a write whose trigger is disabled while it runs (GEN-10): a dialog gives the focus back to the
 * button that opened it when it closes, which a disabled button cannot take, so [work] gives it back once it is over and the button
 * enabled again. A button that is gone by then is left alone.
 */
export async function keepingFocus<T>(work: () => Promise<T>): Promise<T> {
  const trigger = document.activeElement;
  try {
    return await work();
  } finally {
    // After the render that enables the button again, which was scheduled first.
    setTimeout(() => {
      if (document.activeElement === document.body && trigger instanceof HTMLElement && trigger.isConnected) trigger.focus();
    });
  }
}
