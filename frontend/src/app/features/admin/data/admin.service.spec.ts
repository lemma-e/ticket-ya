import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { AdminService } from './admin.service';
describe('AdminService', () => {
  it('should list admin events', () => {
    TestBed.configureTestingModule({
      providers: [AdminService, provideHttpClient(), provideHttpClientTesting()]
    });
    const s = TestBed.inject(AdminService),
      h = TestBed.inject(HttpTestingController);
    s.events().subscribe();
    const r = h.expectOne('/evento/admin/todos');
    expect(r.request.method).toBe('GET');
    r.flush([]);
    h.verify();
  });

  for (const decision of ['APROBAR', 'RECHAZAR'] as const) {
    it(`should send only the refund decision ${decision}`, () => {
      TestBed.configureTestingModule({
        providers: [AdminService, provideHttpClient(), provideHttpClientTesting()]
      });
      const service = TestBed.inject(AdminService);
      const http = TestBed.inject(HttpTestingController);

      service.review(100, decision).subscribe();

      const request = http.expectOne(`/ticket/100/revisar-devolucion?decision=${decision}`);
      expect(request.request.method).toBe('PATCH');
      expect(request.request.body).toBeNull();
      expect(request.request.params.keys()).toEqual(['decision']);
      expect(request.request.params.has('idAdministrador')).toBe(false);
      request.flush({ id: 100 });
      http.verify();
    });
  }
});
