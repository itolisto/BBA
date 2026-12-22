import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { FileUploadComponent } from './file-upload';

describe('FileUploadComponent', () => {
  const file = new File(['a'], 'a.csv', { type: 'text/csv' });

  const render = () => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(FileUploadComponent);
    fixture.componentRef.setInput('label', 'Archivo');
    const taken: File[] = [];
    fixture.componentInstance.fileChange.subscribe((value) => taken.push(value));
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    const zone = host.querySelector<HTMLElement>('.zone')!;
    const input = host.querySelector<HTMLInputElement>('input[type=file]')!;
    const drag = (type: 'dragover' | 'drop') => {
      const event = new Event(type, { cancelable: true });
      Object.defineProperty(event, 'dataTransfer', { value: { files: [file] } });
      zone.dispatchEvent(event);
      fixture.detectChanges();
      return event;
    };
    const pick = () => {
      Object.defineProperty(input, 'files', { configurable: true, value: [file] });
      input.dispatchEvent(new Event('change'));
      fixture.detectChanges();
    };
    const disable = (value: boolean) => {
      fixture.componentRef.setInput('disabled', value);
      fixture.detectChanges();
    };
    return { zone, input, button: host.querySelector('button')!, taken, drag, pick, disable };
  };

  it('takes a picked and a dropped file', () => {
    const { zone, input, button, taken, drag, pick } = render();

    pick();
    drag('drop');

    expect(taken).toEqual([file, file]);
    expect(button.disabled).toBe(false);
    expect(input.disabled).toBe(false);
    expect(zone.hasAttribute('aria-disabled')).toBe(false);
  });

  it('takes nothing while disabled, and still keeps a dropped file from opening in the browser', () => {
    const { zone, input, button, taken, drag, pick, disable } = render();
    disable(true);

    pick();
    const over = drag('dragover');
    expect(zone.classList).not.toContain('over');
    const dropped = drag('drop');

    expect(taken).toEqual([]);
    expect(over.defaultPrevented).toBe(true);
    expect(dropped.defaultPrevented).toBe(true);
    expect(button.disabled).toBe(true);
    expect(input.disabled).toBe(true);
    expect(zone.getAttribute('aria-disabled')).toBe('true');
    expect(zone.classList).toContain('disabled');

    disable(false);
    pick();
    expect(taken).toEqual([file]);
  });
});
