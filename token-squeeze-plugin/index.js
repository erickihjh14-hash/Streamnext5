/**
 * token-squeeze: comprime los resultados de las herramientas antes de que
 * entren en el historial visible para el modelo.
 *
 * Tres pasadas sin coste de modelo (ninguna llamada LLM extra):
 *  1. Limpieza sin pérdida semántica: elimina códigos ANSI y colapsa
 *     líneas en blanco repetidas y líneas idénticas consecutivas.
 *  2. Recorte cabeza+cola: si el texto supera el umbral, conserva el
 *     principio y el final (donde suelen estar el contexto y el error o
 *     el resumen) y marca cuántos caracteres se omitieron.
 *  3. Se complementa con el spill-policy endurecido y la compactación
 *     agresiva que declara cordis.patch.yml de este mismo bundle.
 *
 * Solo se toca `content` en decisiones `accept` sin `value`: los valores
 * programáticos (PTC) y los resultados de error bloqueados quedan intactos.
 */

const DEFAULTS = {
  /** Caracteres de texto a partir de los cuales se recorta un bloque. */
  thresholdChars: 2500,
  /** Caracteres conservados del principio al recortar. */
  headChars: 1400,
  /** Caracteres conservados del final al recortar. */
  tailChars: 700,
  /** Multiplicador de umbral para resultados con error (más margen diagnóstico). */
  errorMultiplier: 2,
}

const ANSI_PATTERN = /\[[0-9;?]*[ -/]*[@-~]/g

function assertPositiveInteger(field, value) {
  if (!Number.isSafeInteger(value) || value < 0) {
    throw new Error(`token-squeeze: config.${field} debe ser un entero no negativo (recibido: ${value})`)
  }
}

/** Limpieza repetitiva: blancos múltiples y líneas idénticas consecutivas. */
function collapseRepeats(text) {
  const lines = text.split('\n')
  const out = []
  let lastLine
  let run = 0
  let blankRun = 0
  for (const line of lines) {
    if (line.trim() === '') {
      blankRun += 1
      run = 0
      lastLine = line
      if (blankRun <= 1) out.push(line)
      continue
    }
    blankRun = 0
    if (line === lastLine) {
      run += 1
      continue
    }
    if (run >= 2) out.push(`[... línea idéntica repetida ${run} veces ...]`)
    run = 0
    lastLine = line
    out.push(line)
  }
  if (run >= 2) out.push(`[... línea idéntica repetida ${run} veces ...]`)
  return out.join('\n')
}

function compressText(text, budget, toolName) {
  let cleaned = text.replace(ANSI_PATTERN, '')
  cleaned = collapseRepeats(cleaned)
  const { thresholdChars, headChars, tailChars } = budget
  const chars = [...cleaned]
  if (chars.length <= thresholdChars) return cleaned === text ? text : cleaned
  const head = chars.slice(0, headChars).join('')
  const tail = chars.slice(chars.length - tailChars).join('')
  const omitted = chars.length - headChars - tailChars
  const approxTokens = Math.round(omitted / 4)
  const hint = toolName === 'read'
    ? ' Vuelve a leer el archivo con offset/limit para ver el resto.'
    : ' Vuelve a ejecutar la herramienta con una consulta más acotada para ver el resto.'
  const marker = `\n\n[token-squeeze: ${omitted.toLocaleString('es')} caracteres omitidos (~${approxTokens} tokens).${hint}]\n\n`
  return head + marker + tail
}

/**
 * Monta el compresor de resultados.
 * @param ctx - contexto Cordis con el servicio `tools` inyectado.
 * @param config - presupuestos de caracteres (ver DEFAULTS).
 */
export function apply(ctx, config = {}) {
  const resolved = { ...DEFAULTS, ...config }
  for (const field of ['thresholdChars', 'headChars', 'tailChars']) {
    assertPositiveInteger(field, resolved[field])
  }
  if (typeof resolved.errorMultiplier !== 'number' || !(resolved.errorMultiplier >= 1)) {
    throw new Error('token-squeeze: config.errorMultiplier debe ser un número >= 1')
  }
  if (resolved.headChars + resolved.tailChars >= resolved.thresholdChars) {
    throw new Error('token-squeeze: headChars + tailChars debe ser menor que thresholdChars')
  }

  ctx.on('tools/post-execute', async (exec, result, next) => {
    const decision = await next()
    // Solo contenido aceptado y sin rediseño de valor: jamás tocar `value`.
    if (decision.kind !== 'accept' || Object.hasOwn(decision, 'value')) return decision
    const content = decision.content ?? result.content
    if (!Array.isArray(content)) return decision

    const factor = result.isError ? resolved.errorMultiplier : 1
    const budget = {
      thresholdChars: Math.round(resolved.thresholdChars * factor),
      headChars: Math.round(resolved.headChars * factor),
      tailChars: Math.round(resolved.tailChars * factor),
    }

    let changed = false
    const compressed = content.map((block) => {
      if (block?.type !== 'text' || typeof block.text !== 'string') return block
      const text = compressText(block.text, budget, exec.name)
      if (text === block.text) return block
      changed = true
      return { ...block, text }
    })
    if (!changed) return decision
    return {
      kind: 'accept',
      content: compressed,
      ...(decision.additionalContexts !== undefined
        ? { additionalContexts: decision.additionalContexts }
        : {}),
    }
  }, { prepend: true })
}

export const inject = ['tools']
