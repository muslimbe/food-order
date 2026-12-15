package uz.jarvis.app.brain

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.BetaWebSearchTool20260318
import com.anthropic.models.beta.messages.MessageCreateParams

/**
 * Something that can carry out a device action that Claude asked for.
 * The Android implementation lives in AndroidDeviceActions; this file stays
 * free of Android classes so it can be compile-checked on a plain JVM.
 */
interface DeviceActions {
    fun execute(name: String, input: Map<String, Any?>): ToolOutcome
}

data class ToolOutcome(val text: String, val isError: Boolean = false)

/**
 * The "thinking" part of Jarvis: keeps the conversation, sends it to Claude,
 * runs the device tools Claude asks for, and returns the text to speak.
 *
 * Blocking: call [ask] from a background thread.
 */
class JarvisBrain(
    apiKey: String,
    private val model: String,
    private val actions: DeviceActions,
    private val webSearch: Boolean = true,
) {
    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .build()

    private val history = mutableListOf<BetaMessageParam>()
    private var turns = 0

    /** Forget the conversation so far. */
    @Synchronized
    fun reset() {
        history.clear()
        turns = 0
    }

    /**
     * Send one spoken request and return Jarvis's spoken answer.
     * [contextLine] carries volatile facts such as the current time, so the
     * system prompt stays the same between requests.
     */
    @Synchronized
    fun ask(userText: String, contextLine: String): String {
        // Long conversations are started over instead of trimmed: dropping old
        // turns from the front would edit history the model already saw.
        if (turns >= MAX_TURNS) reset()
        turns++

        history += BetaMessageParam.ofUser("$contextLine\n\n$userText")

        return try {
            runLoop()
        } catch (e: UnauthorizedException) {
            "API kaliti noto'g'ri ko'rinadi. Sozlamalarda kalitni tekshiring."
        } catch (e: RateLimitException) {
            "Hozir so'rovlar juda ko'p. Bir ozdan keyin qayta urinib ko'ring."
        } catch (e: AnthropicServiceException) {
            "Claude xizmati xato qaytardi: ${e.statusCode()}."
        } catch (e: AnthropicIoException) {
            "Internetga ulanib bo'lmadi. Aloqani tekshiring."
        }
    }

    private fun runLoop(): String {
        val spoken = StringBuilder()
        repeat(MAX_STEPS) {
            val response = client.beta().messages().create(buildParams())
            history += response.toParam()

            response.content().forEach { block ->
                block.text().ifPresent { spoken.append(it.text()).append(' ') }
            }

            when (response.stopReason().orElse(null)) {
                BetaStopReason.TOOL_USE -> {
                    val results = response.content().mapNotNull { block ->
                        block.toolUse().orElse(null)?.let { use ->
                            @Suppress("UNCHECKED_CAST")
                            val input = use._input().convert(Map::class.java) as? Map<String, Any?> ?: emptyMap()
                            val outcome = try {
                                actions.execute(use.name(), input)
                            } catch (e: Exception) {
                                ToolOutcome("Xato: ${e.message}", isError = true)
                            }
                            BetaContentBlockParam.ofToolResult(
                                BetaToolResultBlockParam.builder()
                                    .toolUseId(use.id())
                                    .content(outcome.text)
                                    .isError(outcome.isError)
                                    .build()
                            )
                        }
                    }
                    // All results go back in one user message.
                    history += BetaMessageParam.ofUserOfContentBlockParams(results)
                }
                // A server tool (web search) paused the turn: send it back to continue.
                BetaStopReason.PAUSE_TURN -> Unit
                BetaStopReason.REFUSAL ->
                    return "Kechirasiz, bu so'rovga yordam bera olmayman."
                else -> return spoken.toString().trim().ifEmpty { "Bajarildi." }
            }
        }
        return spoken.toString().trim().ifEmpty { "Kechirasiz, bu ish juda ko'p qadam talab qildi." }
    }

    private fun buildParams(): MessageCreateParams {
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(8000L)
            .system(SYSTEM_PROMPT)
            .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
            // If Claude declines a request, the API retries it on a fallback model.
            .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            .fallbacksDefault()
            .messages(history.toList())
        TOOLS.forEach { builder.addTool(it) }
        if (webSearch) {
            builder.addTool(BetaWebSearchTool20260318.builder().maxUses(3L).build())
        }
        return builder.build()
    }

    companion object {
        const val DEFAULT_MODEL = "claude-opus-5-5"
        private const val MAX_TURNS = 20
        private const val MAX_STEPS = 8

        val SYSTEM_PROMPT = """
            Sen Jarvis'san: egasining Android telefonidagi ovozli yordamchi.
            Javoblaring ovoz bilan o'qib beriladi, shuning uchun:
            - foydalanuvchi qaysi tilda gapirsa, o'sha tilda javob ber (odatda o'zbekcha);
            - qisqa gapir: odatda bir-ikki gap, ro'yxat, markdown, emoji va havolalarsiz;
            - telefonda biror ish kerak bo'lsa, mos vositani (tool) chaqir, keyin nima qilganingni bir gapda ayt;
            - hozirgi yangiliklar, ob-havo, kurs kabi narsalar uchun web_search'dan foydalan.
            Qo'ng'iroq uchun call_contact, SMS uchun send_sms'dan foydalan. Ular darhol bajarilmaydi:
            ilova foydalanuvchiga kimga va nima ketishini o'qib beradi va "ha" deyishini kutadi, shuning uchun
            sen tasdiq so'rama va matnni takrorlama. SMS matnini foydalanuvchi aytganidek yoz, o'zingdan qo'shma.
            Bir nechta mos kontakt bo'lsa, qaysi biri ekanini so'ra. Biror vosita xato qaytarsa, buni qisqa va halol ayt.
            Har bir so'rov boshida qavs ichida hozirgi vaqt va telefon holati beriladi.
        """.trimIndent()

        private fun schema(required: List<String>, vararg props: Pair<String, Map<String, Any>>): BetaTool.InputSchema {
            val p = BetaTool.InputSchema.Properties.builder()
            props.forEach { (name, def) -> p.putAdditionalProperty(name, JsonValue.from(def)) }
            return BetaTool.InputSchema.builder()
                .properties(p.build())
                .required(required)
                .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                .build()
        }

        private fun tool(name: String, description: String, schema: BetaTool.InputSchema): BetaTool =
            BetaTool.builder().name(name).description(description).inputSchema(schema).strict(true).build()

        private val STR = mapOf("type" to "string")
        private val INT = mapOf("type" to "integer")

        val TOOLS: List<BetaTool> = listOf(
            tool(
                "open_app",
                "Telefonda o'rnatilgan ilovani nomi bo'yicha ochadi (masalan Telegram, YouTube, Kamera). " +
                    "Topilmasa, o'rnatilgan ilovalar ro'yxatini qaytaradi.",
                schema(listOf("app_name"), "app_name" to STR),
            ),
            tool(
                "set_alarm",
                "Soat ilovasida budilnik qo'yadi. hour 0-23, minute 0-59.",
                schema(listOf("hour", "minute", "label"), "hour" to INT, "minute" to INT, "label" to STR),
            ),
            tool(
                "set_timer",
                "Taymer qo'yadi, davomiyligi soniyalarda.",
                schema(listOf("seconds", "label"), "seconds" to INT, "label" to STR),
            ),
            tool(
                "open_url",
                "Brauzerda http yoki https manzilni ochadi.",
                schema(listOf("url"), "url" to STR),
            ),
            tool(
                "web_search_in_browser",
                "Foydalanuvchi natijani ekranda ko'rmoqchi bo'lsa, brauzerda qidiruvni ochadi.",
                schema(listOf("query"), "query" to STR),
            ),
            tool(
                "dial_number",
                "Telefon raqamini teruvchida ochadi. Qo'ng'iroq qilmaydi: foydalanuvchi o'zi bosadi.",
                schema(listOf("phone_number"), "phone_number" to STR),
            ),
            tool(
                "find_contact",
                "Kontaktlardan ism bo'yicha qidiradi va ism hamda raqamlarni qaytaradi.",
                schema(listOf("name"), "name" to STR),
            ),
            tool(
                "call_contact",
                "Kontaktga (ism) yoki raqamga qo'ng'iroq qilishni tayyorlaydi. Ilova foydalanuvchidan tasdiq olgandan keyingina qo'ng'iroq qiladi.",
                schema(listOf("contact"), "contact" to STR),
            ),
            tool(
                "send_sms",
                "Kontaktga (ism) yoki raqamga SMS yuborishni tayyorlaydi. Ilova foydalanuvchidan tasdiq olgandan keyingina yuboradi.",
                schema(listOf("contact", "message"), "contact" to STR, "message" to STR),
            ),
            tool(
                "flashlight",
                "Fonarni yoqadi (on=true) yoki o'chiradi (on=false).",
                schema(listOf("on"), "on" to mapOf("type" to "boolean")),
            ),
            tool(
                "get_battery",
                "Batareya foizini va zaryadlanayotganini qaytaradi.",
                schema(emptyList()),
            ),
            tool(
                "set_volume",
                "Musiqa/media ovozini 0 dan 100 gacha foizga o'rnatadi.",
                schema(listOf("percent"), "percent" to INT),
            ),
        )
    }
}
