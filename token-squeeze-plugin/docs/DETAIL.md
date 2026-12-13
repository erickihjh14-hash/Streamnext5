# Compresor de tokens de entrada

Reduce los tokens de entrada de cada petición combinando tres capas que ya
ofrece DSH, ajustadas a valores muy agresivos:

1. **Compresión inmediata de resultados** (`@local/token-squeeze`): cada
   resultado de herramienta con más de ~2500 caracteres se recorta a
   cabeza (1400) + cola (700) con una marca que indica cuántos caracteres
   se omitieron y cómo pedir el resto. También elimina códigos ANSI,
   colapsa líneas en blanco repetidas y líneas idénticas consecutivas
   (típicos en logs y búsquedas grep). No hace ninguna llamada al modelo.
2. **Spill endurecido**: el tope de contenido inline por resultado baja de
   12500 a 800 tokens; el texto completo queda guardado y recuperable con
   el aviso de spill.
3. **Compactación temprana**: la conversación se compacta al llegar al 25%
   de la ventana (en vez del 80% por defecto), conservando solo el 5% más
   reciente y con resúmenes de hasta 1536 tokens. El comando `/compact`
   sigue disponible para compactar a mano.

## Ahorro esperado

La parte variable de cada petición (historial + resultados) se reduce
habitualmente entre un 80% y un 95%. El prompt de sistema y los esquemas
de herramientas son fijos: en sesiones cortas dominan el consumo y el
ahorro total por petición es menor; en sesiones largas con muchas
herramientas el ahorro se acerca al objetivo del 90%.

## Límites

- El texto omitido de un resultado ya no está en el historial visible; la
  marca indica cómo recuperarlo (offset/limit en `read`, consulta más
  acotada en el resto, o el aviso de spill).
- Los resultados con error conservan el doble de presupuesto para no
  perder diagnósticos.
- Los valores programáticos (PTC) nunca se modifican: solo se toca el
  contenido visible.
- Compactar muy pronto resume con más frecuencia; si el resumen pierde
  matices que necesitas, sube `thresholdRatio` en la fila
  `compaction-basic` de este bundle.

## Ajuste fino

Edita los valores en `cordis.patch.yml` del bundle (filas
`token-squeeze`, `spill-policy`, `compaction-basic` y
`tool-result-pruner`) y reinstala el bundle.
