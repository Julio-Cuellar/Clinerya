# Discusión ronda 13 (Luna 6)

## A. Incorporación de F-01…F-11

F-01…F-11 están registrados en §14.13. F-07 coincide con el código: `bookHeldSlot` traduce esas excepciones y restaura el hold (`OnlineBookingService.java:132-134`). F-10 queda correctamente como propuesta del Líder; F-11, como hipótesis pendiente del B3-spike.

M-unknown y M5 siguen en Fase 0. Cada inbox pertenece a su módulo —Payments y Automation, respectivamente— y el paquete (1) autoriza ambas migraciones antes de los consumidores; eso respeta 1.6 e I6 (`plan-clinya-2-v4.md:25, 48, 129, 131, 185-186, 220`). B6b también cuadra en el paquete (4): depende de B6 y M-unknown (`:195, 220`). B12 aparece en los paquetes (4) y (5), aunque su tarea depende de B11, incluido en (5); debe ejecutarse detrás de B11. Lo considero una ambigüedad de secuencia, no una garantía rota, porque el paquete (5) incluye B12 y la integración completa precede a Gate-P (`:201, 214, 220`).

La regla de A5 admite la lectura idempotente: una reentrega ya aplicada hace no-op por inbox; `booking.failed` corresponde al primer procesamiento de un `confirmed` que no pueda reservarse (`:131, 149, 203`). No hay contradicción de garantía en esa distinción.

## B. Hallazgos nuevos (solo CRÍTICA/ALTA)

**N-22 — ALTA: el barrido no invalida un `request.resolved` aún no procesado.** `active_intent_id IS NULL` demuestra que Automation aún no vinculó un evento de pago; no demuestra que el `request.resolved` inicial se haya consumido. Si queda pendiente o se reproduce desde DLQ después de que el barrido dé por vencida la solicitud, Payments todavía puede crear el intent y emitir un QR. El plazo mínimo no lo evita: I6 permite entrega al menos una vez y replay desde DLQ, sin un límite máximo de entrega; el plan no especifica una caducidad o marca de invalidación que Payments compruebe (`plan-clinya-2-v4.md:47-48, 94, 186, 194, 203`). Si el paciente paga, A5 y B12 aún pueden abrir el caso, pero eso no evita cobrar por una solicitud ya vencida. Falta una barrera explícita para que Payments rechace ese evento tardío y una prueba de replay posterior al barrido.

## C. Cierre

La incorporación de F-01…F-11 es fiel en lo revisado. La redelivery ya aplicada queda cubierta por el inbox, y B6b tiene dependencias coherentes. Mantengo abierto N-22 hasta definir cómo se invalida un `request.resolved` tardío.

## G. Veredicto

VEREDICTO: DESACUERDO (1 abiertos: N-22)