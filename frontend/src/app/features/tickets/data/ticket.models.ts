import { EventState } from '../../events/data/event.models';

export interface TicketEntry {
  id: number;
  idCompra: number | null;
  idEvento: string;
  idCliente: string;
  idSector: number;
  idAsiento: number | null;
  idReservaGeneral: number | null;
  precio: number;
  qrCode: string;
  usado: boolean;
  estadoDevolucion: string;
  idAdministradorRevision: string | null;
  fechaRevision: string | null;
}

export interface TicketEventSummary {
  id: string;
  nombre: string;
  fechaHora: string;
  estado: EventState;
}
