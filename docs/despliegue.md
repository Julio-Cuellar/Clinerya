# Guía de despliegue

Qué necesita Clinerya para publicarse y cómo comprobar que quedó bien. Los archivos de Docker, Compose y
nginx del servidor no están en este repositorio (ver `.gitignore`); esta guía indica qué deben cumplir.

## Antes de publicar

- [ ] Construir la web con `VITE_LEGAL_OWNER_NAME`, `VITE_LEGAL_OWNER_ADDRESS` y `VITE_LEGAL_CONTACT_EMAIL`:
      nombre y domicilio del responsable y correo de contacto del aviso de privacidad. No van en el repositorio.
- [ ] Elegir cómo entrará el jurado (sección "Acceso para la evaluación").
- [ ] Generar secretos nuevos. No reutilizar los de `application-local.yml` ni los de pruebas.
- [ ] Confirmar que el CI de `main` está en verde.

## Componentes

| Componente | Requisito |
|---|---|
| Backend | Java 21. `mvn -B clean package` genera `clinerya-app/target/clinerya-app-<versión>.jar`. Puerto 8082 |
| Frontend | Node 22. `npm ci && npm run build` genera `clinerya-frontend/dist` (archivos estáticos) |
| Base de datos | PostgreSQL 16 o 17. Las migraciones se aplican solas al arrancar |
| Mensajería | RabbitMQ |
| Antifraude | Opcional; solo para emitir cobros CoDi. Ver `docs/antifraude.md` |

## Variables

La plantilla es `docs/despliegue.env.example`. Reglas importantes:

- Usar siempre `SPRING_PROFILES_ACTIVE=prod`. **Nunca `local`: ese perfil borra la base de datos en cada
  arranque.** Con `prod`, la aplicación se niega a arrancar si se activa ese borrado.
- Respaldar `MEDICLOUD_ENCRYPTION_KEY` y la carpeta `MEDICLOUD_KEY_STORE_DIR`. Si se pierden o cambian, los
  datos cifrados del expediente no se pueden leer.
- `GOOGLE_OAUTH_CLIENT_ID` y `GOOGLE_OAUTH_CLIENT_SECRET` son obligatorias aunque no se use Google Calendar.
- Guardar en volúmenes persistentes la base de datos, `MEDICLOUD_KEY_STORE_DIR` y `APP_FILE_UPLOAD_DIRECTORY`.

## Proxy y HTTPS

Todo se sirve desde un mismo dominio con HTTPS; sin HTTPS la cookie de sesión no funciona.

| Ruta | Destino |
|---|---|
| `/api/` | Backend, puerto 8082, conservando la ruta completa |
| `/ws` | Backend, puerto 8082, con soporte de WebSocket |
| Cualquier otra | Archivos de `dist`; si el archivo no existe, devolver `index.html` |

La última regla es necesaria para abrir directamente `/terminos`, `/privacidad`, `/planes`, `/confirm-staff`,
`/reset-password`, `/accept-sharing` y `/share-view`. El proxy debe aceptar cuerpos de al menos 10 MB, no
publicar `/actuator` y reenviar `X-Forwarded-For`.

## Acceso para la evaluación

Con los valores por defecto **nadie puede completar el registro**: el código de verificación solo se escribe
en el log del backend y, sin Stripe, una clínica nueva no puede obtener un plan. Hay que elegir una opción:

1. **Cuenta demo (recomendada).** `APP_DEV_SEED_ENABLED=true` con `APP_DEV_SEED_EMAIL` y
   `APP_DEV_SEED_PASSWORD` propios. Crea una clínica con plan Max y datos ficticios. La contraseña por defecto
   está publicada en el repositorio: no debe usarse. Si la cuenta ya existe, no se modifica.
2. **Registro abierto.** Requiere correo (`APP_EMAIL_VERIFICATION_ENABLED=true` y `MAIL_*`) y Stripe
   (`APP_BILLING_STRIPE_ENABLED=true`, sus dos claves y el webhook). Con claves de prueba de Stripe no se
   cobra dinero real.

## Webhooks

| Servicio | URL |
|---|---|
| Google Calendar (redirección OAuth) | `https://<dominio>/api/v1/integrations/google-calendar/callback` |
| Stripe | `https://<dominio>/api/v1/billing/webhook` |
| Pey, WhatsApp y Telegram | La muestra cada clínica en Configuración > Integraciones |

## Comprobación después de desplegar

1. `GET /actuator/health` desde el servidor responde `UP`. Durante el arranque es normal `OUT_OF_SERVICE`.
2. `https://<dominio>/api/v1/public/plans` responde 200.
3. `/terminos` y `/privacidad` abren directamente y también al recargar.
4. Se puede iniciar sesión con la cuenta de evaluación y la sesión sigue activa al recargar.
5. Reiniciar el backend no borra datos.

## Al terminar la evaluación

Los términos y condiciones prometen eliminar los datos al concluir las pruebas y la evaluación del jurado:

- [ ] Apagar la aplicación.
- [ ] Borrar la base de datos, los archivos subidos, la carpeta de llaves y las colas de RabbitMQ.
- [ ] Borrar los respaldos y los logs, que pueden contener datos personales.
- [ ] Revocar las claves de Google, Stripe, Pey, mensajería e inteligencia artificial, y quitar sus webhooks.
