import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { submit } from '@angular/forms/signals';
import { provideRouter } from '@angular/router';
import { throwError } from 'rxjs';
import { AuthService } from '../../../core/auth/auth.service';
import { Login } from './login';

describe('Login', () => {
  let component: Login;
  let fixture: ComponentFixture<Login>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [Login],
      providers: [provideRouter([]), provideHttpClient()]
    }).compileComponents();

    fixture = TestBed.createComponent(Login);
    component = fixture.componentInstance;
    await fixture.whenStable();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('should start with an invalid empty form', () => {
    expect(component.loginForm().invalid()).toBe(true);
  });

  it.each([
    { status: 401, message: 'Usuario o contraseña incorrectos' },
    {
      status: 429,
      message: 'Demasiados intentos. Esperá un momento antes de volver a iniciar sesión'
    },
    {
      status: 503,
      message: 'El inicio de sesión no está disponible temporalmente. Intenta más tarde'
    }
  ])('shows a safe message for HTTP $status', async ({ status, message }) => {
    const login = vi
      .spyOn(TestBed.inject(AuthService), 'login')
      .mockReturnValue(
        throwError(() => new HttpErrorResponse({ status, error: 'internal detail' }))
      );

    component.loginModel.set({ idUsuario: 'synthetic', password: 'synthetic-password' });
    expect(await submit(component.loginForm)).toBe(false);
    fixture.detectChanges();

    expect(login).toHaveBeenCalledTimes(1);
    expect(component.serverError()).toBe(message);
    expect(fixture.nativeElement.querySelector('.login-error')?.textContent).toContain(message);
    login.mockRestore();
  });
});
