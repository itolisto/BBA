import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { TableComponent } from './table';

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
