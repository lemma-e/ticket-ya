import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuthStore } from '../../../core/auth/auth.store';
import { MyTicketsPage } from './my-tickets';

describe('MyTicketsPage', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [MyTicketsPage],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: AuthStore, useValue: { idUsuario: signal('cliente1') } }
      ]
    }).compileComponents();

    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  for (const estado of ['PUBLICADO', 'AGOTADO', 'SUSPENDIDO', 'CANCELADO', 'FINALIZADO']) {
    it(`should preserve the ticket and only link to a public event (${estado})`, async () => {
      const fixture = TestBed.createComponent(MyTicketsPage);
      fixture.detectChanges();

      httpMock.expectOne('/ticket/clientes/cliente1').flush([
        {
          id: 10,
          idCompra: 5,
          idEvento: 'evento1',
          idCliente: 'cliente1',
          idSector: 2,
          idAsiento: null,
          idReservaGeneral: 8,
          precio: 9000,
          qrCode: 'TICKETYA-QR-PRUEBA',
          usado: false,
          estadoDevolucion: 'SIN_SOLICITUD',
          idAdministradorRevision: null,
          fechaRevision: null
        }
      ]);

      httpMock.expectOne('/ticket/10/evento').flush({
        id: 'evento1',
        nombre: 'Festival',
        fechaHora: '2026-11-30T20:00:00',
        estado
      });
      await fixture.whenStable();
      fixture.detectChanges();

      const compiled = fixture.nativeElement as HTMLElement;
      expect(compiled.textContent).toContain('Festival');
      expect(compiled.textContent).toContain('Entrada #10');
      expect(compiled.querySelector('app-ticket-qr')).not.toBeNull();
      const link = compiled.querySelector<HTMLAnchorElement>('.event-link');

      if (estado === 'PUBLICADO' || estado === 'AGOTADO') {
        expect(link?.getAttribute('href')).toBe('/eventos/evento1');
      } else {
        expect(link).toBeNull();
      }
    });
  }
});
