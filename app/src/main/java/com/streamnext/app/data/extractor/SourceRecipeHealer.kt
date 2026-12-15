package com.streamnext.app.data.extractor

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Auto-sanación de recetas (A2 del plan).
 *
 * Problema: un sitio renombra un atributo (`data-src` → `data-litespeed-src`),
 * mueve los botones de servidor o cambia la clave del `__NEXT_DATA__`, y la
 * fuente se queda sin streams. Hoy eso exige editar código y publicar.
 *
 * Estrategia: en vez de adivinar, se **descubre** en el HTML actual qué
 * selectores/atributos están usando realmente el sitio y se propone una receta
 * nueva. La propuesta se valida ([SourceRecipeMath.isSanePatch]) antes de
 * aplicarse, y si no aguanta el test de humo la fuente se oculta del catálogo.
 *
 * Todo determinista y puro (sin red, sin LLM): así es testeable. El hook de LLM
 * ([SourceRecipeHealer.LlmAdvisor]) queda como interfaz para cuando se quiera
 * conectar diagnóstico semántico.
 */
object SourceRecipeHealer {

    /** Atributos donde los sitios esconden la URL de un embed. */
    private val URL_ATTRIBUTE_CANDIDATES = listOf(
        "data-src", "data-lazy-src", "data-litespeed-src", "data-iframe",
        "data-embed", "data-url", "data-link", "data-player", "href"
    )

    /** Prefijos de botón/opción de servidor. */
    private val SERVER_HINT_TOKENS = listOf("server", "player", "option", "signal")

    /**
     * Analiza el HTML actual y propone una receta nueva para [recipe].
     *
     * Devuelve null si no encuentra nada mejor que lo que ya había (no tiene
     * sentido quemar un ciclo de parche para nada).
     */
    fun proposePatch(recipe: SourceRecipe, html: String): RecipeProposal? {
        val doc: Document = runCatching { Jsoup.parse(html) }.getOrNull() ?: return null

        val buttons = discoverServerButtons(doc, recipe.selectors.serverButtons)
        val iframes = discoverIframeSelectors(doc)
        val attrs = discoverLinkAttributes(doc, iframes)
        val proposed = RecipeSelectors(
            serverButtons = buttons,
            iframeSelectors = iframes,
            // Las claves de __NEXT_DATA__ no se descubren por nombre: se mantienen
            // las de la receta (son específicas del framework, no del HTML).
            nextDataKeys = recipe.selectors.nextDataKeys,
            linkAttributes = attrs,
            directLinks = recipe.selectors.directLinks
        )

        if (proposed.isEmpty) return null
        if (!SourceRecipeMath.isSanePatch(recipe.selectors, proposed)) return null

        val diff = SourceRecipeMath.diff(recipe.selectors, proposed)
        val reason = buildString {
            append("Auto-sanación: ")
            if (diff.addedSelectors.isNotEmpty()) append("+${diff.addedSelectors.size} reglas nuevas ")
            if (diff.removedSelectors.isNotEmpty()) append("−${diff.removedSelectors.size} obsoletas")
        }.trim().ifBlank { "Auto-sanación sin cambios netos" }

        return RecipeProposal(selectors = proposed, reason = reason, diff = diff)
    }

    /**
     * Aplica una propuesta si (y solo si) supera la validación. Devuelve la
     * receta nueva con la versión subida, o null si se rechaza.
     */
    fun applyPatch(
        recipe: SourceRecipe,
        proposal: RecipeProposal,
        nowMs: Long = System.currentTimeMillis()
    ): SourceRecipe? {
        if (!SourceRecipeMath.isSanePatch(recipe.selectors, proposal.selectors)) return null
        return recipe.bump(proposal.selectors, reason = proposal.reason, nowMs = nowMs)
    }

    // ---------- descubrimiento ----------

    /** Botones/opciones de servidor: busca elementos cuyo nombre/atributo/texto encaje. */
    private fun discoverServerButtons(doc: Document, previous: List<String>): List<String> {
        val found = LinkedHashSet<String>()
        // 1. Los que la receta ya usaba y que SIGUEN existiendo: se conservan.
        previous.forEach { sel ->
            if (runCatching { doc.select(sel) }.getOrDefault(emptyList()).isNotEmpty()) found.add(sel)
        }
        // 2. Descubrimiento: elemento que huele a servidor Y lleva una URL.
        //    Se incluye el TEXTO propio ("Servidor 1") y la clase de los ancestros
        //    (`ul.servers-list`), que es donde los sitios esconden la pista cuando
        //    renombran atributos.
        doc.allElements.forEach { el ->
            val own = (
                el.tagName() + " " + el.className() + " " +
                    el.attributes().html() + " " + el.ownText()
                ).lowercase()
            val smells = SERVER_HINT_TOKENS.any { it in own } || ancestorHint(el) != null
            if (!smells) return@forEach

            val urlAttr = URL_ATTRIBUTE_CANDIDATES.firstOrNull { a ->
                el.hasAttr(a) && el.attr(a).trim().lowercase().startsWith("http")
            } ?: return@forEach

            val base = el.tagName()
            val cls = el.classNames().firstOrNull { c ->
                SERVER_HINT_TOKENS.any { t -> t in c.lowercase() }
            }
            val self = if (cls != null) "$base.$cls" else base
            val ancestor = ancestorHint(el)
            found.add(if (ancestor != null) "$ancestor $self[$urlAttr]" else "$self[$urlAttr]")
        }
        return found.take(8)
    }

    /** Selector del ancestro más cercano cuya clase contenga una pista de servidor. */
    private fun ancestorHint(el: org.jsoup.nodes.Element): String? {
        var p = el.parent()
        while (p != null && p.tagName() != "body" && p.tagName() != "html") {
            val cls = p.classNames().firstOrNull { c ->
                SERVER_HINT_TOKENS.any { t -> t in c.lowercase() }
            }
            if (cls != null) return "${p.tagName()}.$cls"
            p = p.parent()
        }
        return null
    }

    /** Iframes reales de la página, con el selector mínimo que los atrapa. */
    private fun discoverIframeSelectors(doc: Document): List<String> {
        val found = LinkedHashSet<String>()
        doc.select("iframe").forEach { f ->
            URL_ATTRIBUTE_CANDIDATES.forEach { attr ->
                if (f.hasAttr(attr) && f.attr(attr).isNotBlank()) {
                    found.add("iframe[$attr]")
                }
            }
        }
        // Id contenedor si existe (ayuda al selector del extractor real).
        doc.select("iframe").forEach { f ->
            val parentId = f.parent()?.id()?.takeIf { it.isNotBlank() }
            if (parentId != null) found.add("#$parentId iframe")
        }
        return found.sortedBy { it.length }.take(8)
    }

    /** Atributos con URL descubiertos en los iframes. */
    private fun discoverLinkAttributes(doc: Document, iframeSelectors: List<String>): List<String> {
        val found = LinkedHashSet<String>()
        doc.select("iframe").forEach { f ->
            URL_ATTRIBUTE_CANDIDATES.forEach { attr ->
                if (f.hasAttr(attr) && f.attr(attr).trim().lowercase().startsWith("http")) {
                    found.add(attr)
                }
            }
        }
        return found.sorted().take(8)
    }

    /**
     * Interfaz para diagnóstico semántico con LLM. Hoy NO se usa: la heurística
     * determinista basta y no gasta tokens ni depende de red. Queda declarada
     * para conectar más adelante si la heurística no acierta.
     */
    interface LlmAdvisor {
        suspend fun suggestSelectors(recipe: SourceRecipe, html: String): RecipeSelectors?
    }
}

/** Propuesta de parche con su justificación. */
data class RecipeProposal(
    val selectors: RecipeSelectors,
    val reason: String,
    val diff: RecipeDiff
)