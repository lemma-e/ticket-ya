import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthStore } from '../../core/auth/auth.store';
import { NotificationsPage } from './notifications-page';

describe('NotificationsPage', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [NotificationsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: AuthStore, useValue: { idUsuario: signal('cliente-01') } }
      ]
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  for (const tipo of ['COMPRA', 'CAMBIO', 'CANCELACION', 'ARTISTA']) {
    it(`should link ${tipo} to the corresponding accessible view`, async () => {
      const fixture = TestBed.createComponent(NotificationsPage);
      fixture.detectChanges();

      httpMock.expectOne('/clientes/cliente-01/notificaciones').flush([
        {
          id: 1,
          tipo,
          idEvento: 'evento1',
          idCliente: 'cliente-01',
          mensaje: 'Aviso de prueba',
          fechaCreacion: '2026-11-30T20:00:00Z'
        }
      ]);
      await fixture.whenStable();
      fixture.detectChanges();

      const compiled = fixture.nativeElement as HTMLElement;
      const link = compiled.querySelector<HTMLAnchorElement>('.notification-card a');
      expect(link?.getAttribute('href')).toBe(
        tipo === 'ARTISTA' ? '/eventos/evento1' : '/mis-entradas'
      );
    });
  }

  it('should load notifications', () => {
    const fixture = TestBed.createComponent(NotificationsPage);
    fixture.detectChanges();

    httpMock.expectOne('/clientes/cliente-01/notificaciones').flush([]);

    fixture.detectChanges();
    expect(fixture.componentInstance.loading()).toBe(false);
  });
});
