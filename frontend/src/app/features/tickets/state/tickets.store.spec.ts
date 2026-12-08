import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AuthStore } from '../../../core/auth/auth.store';
import { TicketsStore } from './tickets.store';
import { TicketEntry } from '../data/ticket.models';

describe('TicketsStore', () => {
  let store: TicketsStore;
  let httpMock: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        TicketsStore,
        provideHttpClient(),
        provideHttpClientTesting(),
        {
          provide: AuthStore,
          useValue: {
            idUsuario: signal('cliente1').asReadonly()
          }
        }
      ]
    });

    store = TestBed.inject(TicketsStore);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpMock.verify());

  const ticket: TicketEntry = {
    id: 10,
    idCompra: 5,
    idEvento: 'evento1',
    idCliente: 'cliente1',
    idSector: 2,
    idAsiento: null,
    idReservaGeneral: 8,
    precio: 9000,
    qrCode: 'TICKETYA-QR',
    usado: false,
    estadoDevolucion: 'SIN_SOLICITUD',
    idAdministradorRevision: null,
    fechaRevision: null
  };

  it('should load tickets and event summary without using the public detail', () => {
    store.load();

    httpMock.expectOne('/ticket/clientes/cliente1').flush([ticket]);
    httpMock.expectNone('/evento/evento1');

    httpMock.expectOne('/ticket/10/evento').flush({
      id: 'evento1',
      nombre: 'Festival',
      fechaHora: '2026-11-30T20:00:00',
      estado: 'PUBLICADO'
    });

    expect(store.tickets().length).toBe(1);
    expect(store.eventFor(store.tickets()[0])?.nombre).toBe('Festival');
    expect(store.loading()).toBe(false);
  });

  it('should retain cancelled event history and request one summary per event', () => {
    store.load();

    httpMock.expectOne('/ticket/clientes/cliente1').flush([
      { ...ticket, estadoDevolucion: 'DEVUELTA' },
      { ...ticket, id: 11, estadoDevolucion: 'DEVUELTA' }
    ]);

    httpMock.expectNone('/ticket/11/evento');
    httpMock.expectNone('/evento/evento1');
    httpMock.expectOne('/ticket/10/evento').flush({
      id: 'evento1',
      nombre: 'Festival cancelado',
      fechaHora: '2026-11-30T20:00:00',
      estado: 'CANCELADO'
    });

    expect(store.tickets().length).toBe(2);
    expect(store.eventFor(store.tickets()[0])?.estado).toBe('CANCELADO');
    expect(store.eventFor(store.tickets()[1])?.nombre).toBe('Festival cancelado');
    expect(store.loading()).toBe(false);
  });

  it('should retain the ticket if its authorized event summary is unavailable', () => {
    store.load();

    httpMock.expectOne('/ticket/clientes/cliente1').flush([ticket]);
    httpMock.expectOne('/ticket/10/evento').flush(null, {
      status: 404,
      statusText: 'Not Found'
    });

    httpMock.expectNone('/evento/evento1');
    expect(store.tickets()).toEqual([ticket]);
    expect(store.eventFor(ticket)).toBeNull();
    expect(store.loading()).toBe(false);
    expect(store.error()).toBeNull();
  });

  it('should discard a summary referring to a different event', () => {
    store.load();

    httpMock.expectOne('/ticket/clientes/cliente1').flush([ticket]);
    httpMock.expectOne('/ticket/10/evento').flush({
      id: 'evento-ajeno',
      nombre: 'Otro evento',
      fechaHora: '2026-11-30T20:00:00',
      estado: 'CANCELADO'
    });

    expect(store.tickets()).toEqual([ticket]);
    expect(store.eventFor(ticket)).toBeNull();
    expect(store.events().size).toBe(0);
  });

  it('should handle empty tickets', () => {
    store.load();

    httpMock.expectOne('/ticket/clientes/cliente1').flush([]);

    expect(store.empty()).toBe(true);
    expect(store.loading()).toBe(false);
  });
});
