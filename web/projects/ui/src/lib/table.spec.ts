import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { TableComponent, scrollEdges } from './table';

describe('bba-table (server-side sort and paging)', () => {
  const create = (sort: string | null) => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(TableComponent);
    fixture.componentRef.setInput('label', 'Partidas');
    fixture.componentRef.setInput('sort', sort);
    const asked: string[] = [];
    fixture.componentInstance.sortChange.subscribe((value) => asked.push(value));
    return { fixture, asked };
  };

  it('asks for a field ascending first, and reverses it when it is already the sort', () => {
    const { fixture, asked } = create('date');
    fixture.componentInstance.toggle('number');
    fixture.componentInstance.toggle('date');
    expect(asked).toEqual(['number', '-date']);
  });

  it('goes back to ascending from descending', () => {
    const { fixture, asked } = create('-date');
    fixture.componentInstance.toggle('date');
    expect(asked).toEqual(['date']);
  });

  it('shows the pager only when paged, with the caption for screen readers', () => {
    const { fixture } = create(null);
    fixture.detectChanges();
    const host = fixture.nativeElement as HTMLElement;
    expect(host.querySelector('caption')?.textContent).toContain('Partidas');
    expect(host.querySelector('nav')).toBeNull();
    fixture.componentRef.setInput('paged', true);
    fixture.detectChanges();
    expect(host.querySelector('nav')).not.toBeNull();
  });
});

describe('the table edge cue (scrollEdges)', () => {
  it('shows nothing when the table fits', () => {
    expect(scrollEdges(0, 600, 600)).toEqual({ start: false, end: false });
    expect(scrollEdges(0, 600, 600.5)).toEqual({ start: false, end: false });
  });

  it('shows the end edge at the start of a wide table', () => {
    expect(scrollEdges(0, 600, 1200)).toEqual({ start: false, end: true });
  });

  it('shows both edges in the middle and only the start at the end', () => {
    expect(scrollEdges(300, 600, 1200)).toEqual({ start: true, end: true });
    expect(scrollEdges(600, 600, 1200)).toEqual({ start: true, end: false });
  });
});

describe('bba-table frame', () => {
  it('marks the wrapper for a sticky first column only when asked', () => {
    TestBed.configureTestingModule({ providers: [provideTranslateService()] });
    const fixture = TestBed.createComponent(TableComponent);
    fixture.componentRef.setInput('label', 'Partidas');
    fixture.detectChanges();
    const wrap = (fixture.nativeElement as HTMLElement).querySelector('.table-wrap')!;
    expect(wrap.classList.contains('sticky-first')).toBe(false);
    fixture.componentRef.setInput('stickyFirstColumn', true);
    fixture.detectChanges();
    expect(wrap.classList.contains('sticky-first')).toBe(true);
    expect((fixture.nativeElement as HTMLElement).querySelector('.table-frame')).not.toBeNull();
  });
});
