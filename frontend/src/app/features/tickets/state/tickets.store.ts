import { HttpErrorResponse } from '@angular/common/http';
import { computed, inject, Injectable, signal } from '@angular/core';
import { catchError, finalize, forkJoin, map, of, switchMap } from 'rxjs';
import { AuthStore } from '../../../core/auth/auth.store';
import { TicketEntry, TicketEventSummary } from '../data/ticket.models';
import { TicketsService } from '../data/tickets.service';

@Injectable()
export class TicketsStore {
  private readonly authStore = inject(AuthStore);
  private readonly ticketsService = inject(TicketsService);

  readonly tickets = signal<TicketEntry[]>([]);
  readonly events = signal<ReadonlyMap<string, TicketEventSummary>>(new Map());
  readonly loading = signal(false);
  readonly error = signal<string | null>(null);

  readonly empty = computed(() => !this.loading() && this.tickets().length === 0);

  load(): void {
    const idCliente = this.authStore.idUsuario();

    if (!idCliente) {
      this.error.set('No pudimos identificar tu sesion');
      return;
    }

    this.loading.set(true);
    this.error.set(null);
    this.tickets.set([]);
    this.events.set(new Map());

    this.ticketsService
      .getByClient(idCliente)
      .pipe(
        switchMap((tickets) => {
          this.tickets.set(tickets);

          const byEvent = new Map<string, TicketEntry>();
          for (const ticket of tickets) {
            if (!byEvent.has(ticket.idEvento)) {
              byEvent.set(ticket.idEvento, ticket);
            }
          }

          if (byEvent.size === 0) {
            return of([] as (TicketEventSummary | null)[]);
          }

          return forkJoin(
            [...byEvent.values()].map((ticket) =>
              this.ticketsService.getEventSummary(ticket.id).pipe(
                map((event) => (event.id === ticket.idEvento ? event : null)),
                catchError(() => of(null))
              )
            )
          );
        }),
        finalize(() => this.loading.set(false))
      )
      .subscribe({
        next: (events) => {
          const byId = new Map<string, TicketEventSummary>();

          for (const event of events) {
            if (event) {
              byId.set(event.id, event);
            }
          }

          this.events.set(byId);
        },
        error: (error: HttpErrorResponse) => {
          if (error.status === 403) {
            this.error.set('No tenes permisos para ver estas entradas');
            return;
          }

          this.error.set('No pudimos cargar tus entradas');
        }
      });
  }

  eventFor(ticket: TicketEntry): TicketEventSummary | null {
    return this.events().get(ticket.idEvento) ?? null;
  }
}
