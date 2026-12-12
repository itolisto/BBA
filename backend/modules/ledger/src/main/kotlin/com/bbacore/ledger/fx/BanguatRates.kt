package com.bbacore.ledger.fx

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** The reference rate Banguat published: [rate] quetzales per US dollar, in force on [date]. */
internal data class BanguatRate(
    val date: LocalDate,
    val rate: BigDecimal,
)

/**
 * The port to Banguat's published reference rate (UC-INT-010 A2, BR-INT-015, ADR-0027): one call, the rate of the day. The
 * implementation is [HttpBanguatRates]; tests use a stub, never the network. A failure of any kind (network, timeout, a reply that is
 * not the expected shape) answers null: the job writes nothing and tries again at its next run.
 */
internal interface BanguatRates {
    /** Banguat's reference rate of today, or null when it cannot be had or its reply does not read as a rate. */
    fun today(): BanguatRate?
}

/**
 * Banguat's SOAP 1.1 web service `TipoCambioDia` (`https://www.banguat.gob.gt/variables/ws/TipoCambio.asmx`), the one call the job
 * needs. The reply's XML is read with doctype declarations and external entities refused. Only built when
 * `bba.fx.banguat.enabled` is true (production's default; off on the local, e2e and test stacks). Banguat states the web service is
 * not its official publication (the official rate is the one on its home page): the rate is written as `BANGUAT` and a person may
 * void it and type the home page's with UC-INT-010 (BR-INT-014).
 */
@Component
@ConditionalOnProperty(name = ["bba.fx.banguat.enabled"], havingValue = "true", matchIfMissing = false)
internal class HttpBanguatRates(
    @param:Value("\${bba.fx.banguat.url:https://www.banguat.gob.gt/variables/ws/TipoCambio.asmx}") private val url: String,
) : BanguatRates {
    private val log = LoggerFactory.getLogger(HttpBanguatRates::class.java)
    private val client: HttpClient =
        HttpClient
            .newBuilder()
            .connectTimeout(Duration.ofSeconds(CONNECT_SECONDS))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()

    @Suppress("TooGenericExceptionCaught")
    override fun today(): BanguatRate? =
        try {
            val request =
                HttpRequest
                    .newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(REQUEST_SECONDS))
                    .header("Content-Type", "text/xml; charset=utf-8")
                    .header("SOAPAction", "http://www.banguat.gob.gt/variables/ws/TipoCambioDia")
                    .POST(HttpRequest.BodyPublishers.ofString(ENVELOPE))
                    .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
            if (response.statusCode() != HTTP_OK) {
                log.warn("Banguat answered {}", response.statusCode())
                null
            } else {
                parse(response.body())
            }
        } catch (e: Exception) {
            log.warn("Banguat's rate could not be fetched: {}", e.toString())
            null
        }

    internal companion object {
        private const val CONNECT_SECONDS = 5L
        private const val REQUEST_SECONDS = 10L
        private const val HTTP_OK = 200
        private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
        private const val ENVELOPE =
            """<?xml version="1.0" encoding="utf-8"?>""" +
                """<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body>""" +
                """<TipoCambioDia xmlns="http://www.banguat.gob.gt/variables/ws/"/></soap:Body></soap:Envelope>"""

        private fun textOf(
            node: Element,
            name: String,
        ): String? {
            val child = node.getElementsByTagNameNS("*", name).item(0)
            return child?.textContent?.trim()
        }

        /** The first `<VarDolar>` of the reply: its `fecha` (dd/MM/yyyy) and `referencia`; null when either does not read. */
        @Suppress("TooGenericExceptionCaught", "ReturnCount", "SwallowedException")
        fun parse(xml: ByteArray): BanguatRate? {
            return try {
                val factory = DocumentBuilderFactory.newInstance()
                factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                factory.isNamespaceAware = true
                val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
                val node = doc.getElementsByTagNameNS("*", "VarDolar").item(0) as? Element ?: return null
                val date = textOf(node, "fecha") ?: return null
                val rate = textOf(node, "referencia") ?: return null
                BanguatRate(LocalDate.parse(date, DAY), BigDecimal(rate))
            } catch (e: Exception) {
                null
            }
        }
    }
}
