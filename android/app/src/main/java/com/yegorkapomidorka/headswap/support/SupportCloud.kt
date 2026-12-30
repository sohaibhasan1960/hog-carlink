package com.yegorkapomidorka.headswap.support

import android.content.Context
import android.content.SharedPreferences
import com.yegorkapomidorka.headswap.AppLog
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * HOG CarLink: запросы поддержки через Firebase (проект hog-carlink) без SDK - REST Identity Toolkit + Firestore
 * на HttpURLConnection и org.json. Клиент входит анонимно; владелец - тот, чей uid записан в owners/{uid}
 * (создаётся один раз кодом владельца, проверка в правилах Firestore). Ключ API не секрет: защищают правила.
 * Все сетевые вызовы блокирующие - только не с главной нити.
 */
class SupportCloud internal constructor(
    private val sp: SharedPreferences,
    /** Подмена сети в тестах: (метод, адрес, тело) -> ответ; null - настоящая сеть. */
    private val fakeNet: ((String, String, String?) -> String)? = null,
) {
    constructor(ctx: Context) : this(ctx.applicationContext.getSharedPreferences("support", Context.MODE_PRIVATE))

    data class Request(
        val id: String,
        val uid: String,
        val name: String,
        val phone: String,
        val car: String,
        val app: String,
        val text: String,
        val report: String,
        val status: String,
        val createdAt: String,
        val reply: String,
        val repliedAt: String,
    )

    val uid: String? get() = sp.getString(K_UID, null)

    /** Владелец подтверждён на этом телефоне (owners/{uid} существует). */
    var isOwner: Boolean
        get() = sp.getBoolean(K_OWNER, false)
        private set(v) = sp.edit().putBoolean(K_OWNER, v).apply()

    /** Время последнего просмотренного владельцем запроса (RFC 3339) - для уведомлений о новых. */
    var ownerSeen: String
        get() = sp.getString(K_OWNER_SEEN, "") ?: ""
        set(v) = sp.edit().putString(K_OWNER_SEEN, v).apply()

    /** Ответы, которые клиент уже видел (id запроса -> repliedAt). */
    fun replySeen(id: String): String = sp.getString(K_REPLY_SEEN + id, "") ?: ""
    fun markReplySeen(id: String, at: String) = sp.edit().putString(K_REPLY_SEEN + id, at).apply()

    /** Клиент отправлял запросы - фоновой проверке есть что смотреть. */
    val hasSent: Boolean get() = sp.getBoolean(K_SENT, false)

    // ---------------- вход ----------------

    /**
     * Замок - на процесс ([ACCOUNT_LOCK]), а не на экземпляр: экран активации, UsageSeen, SupportJob и отчёты создают
     * свои SupportCloud. С замком на экземпляре двое сразу заводили два анонимных аккаунта на один телефон, и лицензия
     * могла остаться у того, чей uid перезаписан (docs/quality/capa.md, CAPA-2).
     */
    @Throws(IOException::class)
    fun token(): String = synchronized(ACCOUNT_LOCK) { tokenLocked() }

    private fun tokenLocked(): String {
        val now = System.currentTimeMillis()
        val cached = sp.getString(K_ID_TOKEN, null)
        if (cached != null && sp.getLong(K_EXPIRES, 0) - now > REFRESH_MARGIN_MS) return cached
        val refresh = sp.getString(K_REFRESH, null)
        if (refresh != null) {
            try {
                val body = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refresh, "UTF-8")
                val r = http("POST", "$SECURE_TOKEN?key=$API_KEY", body, null, form = true)
                return store(r.getString("id_token"), r.getString("refresh_token"), r.getString("user_id"), r.getString("expires_in"))
            } catch (e: HttpError) {
                // HOG: новый анонимный аккаунт - только когда Firebase прямо говорит, что токен/пользователь мёртв.
                // Раньше любой 400/401/403 (ограничение ключа API, часы, сбой) сбрасывал владельца и лицензию
                // продавца (ревью 2026-12-03, п.76). Остальное - временно: не терять вход, повторим позже.
                if (!refreshIsDead(e.code, e.body)) {
                    AppLog.i("поддержка: токен не обновился (${e.code}), повторю позже", true)
                    throw e
                }
                AppLog.i("поддержка: токен недействителен (${e.code}), вхожу заново", true)
            }
        }
        val r = http("POST", "$SIGN_UP?key=$API_KEY", JSONObject().put("returnSecureToken", true).toString(), null)
        isOwner = false
        if (googleEmail.isNotBlank()) {
            // новый анонимный uid: вход Google и лицензия были у прежнего - войти заново (AccountGate покажет экран входа)
            AppLog.i("поддержка: сессия Google потеряна, нужен повторный вход", true)
            sp.edit().remove(K_G_EMAIL).remove(K_G_NAME).apply()
        }
        clearLicense()
        return store(r.getString("idToken"), r.getString("refreshToken"), r.getString("localId"), r.getString("expiresIn"))
    }

    /** Вход Google привязан к этому телефону: почта и имя для экрана поддержки; пусто - анонимно. */
    val googleEmail: String get() = sp.getString(K_G_EMAIL, "") ?: ""
    val googleName: String get() = sp.getString(K_G_NAME, "") ?: ""

    /**
     * HOG CarLink (ADR 0091): почта, введённая вручную, где вход Google недоступен (Android 13, Huawei). Не проверена:
     * в profiles уходит с verified=false. Не привязана к uid - переживает новый анонимный аккаунт.
     */
    var contactEmail: String
        get() = sp.getString(K_C_EMAIL, "") ?: ""
        set(v) = sp.edit().putString(K_C_EMAIL, v.trim().take(120)).apply()

    /** HOG CarLink (ADR 0091): телефон по желанию; пусто - не дал. Только в profiles/{uid}, в журнал не пишется. */
    var phone: String
        get() = sp.getString(K_PHONE, "") ?: ""
        set(v) = sp.edit().putString(K_PHONE, normPhone(v).take(20)).apply()

    /** Шаг «телефон (по желанию)» уже показан - больше не спрашиваем. */
    var phoneAsked: Boolean
        get() = sp.getBoolean(K_PHONE_ASKED, false)
        set(v) = sp.edit().putBoolean(K_PHONE_ASKED, v).apply()

    /** Шаг «телефон» начат после входа Google и не закончен - показать снова (пересоздание активности, смерть процесса). */
    var phonePending: Boolean
        get() = sp.getBoolean(K_PHONE_PENDING, false)
        set(v) = sp.edit().putBoolean(K_PHONE_PENDING, v).apply()

    /** Почта аккаунта: Google (проверена) или введённая вручную; пусто - почты нет. */
    val accountEmail: String get() = googleEmail.ifBlank { contactEmail }

    /** Сборка продавца: телефон без службы входа Google - лицензия запрашивается анонимно и ждёт владельца. */
    var skipGoogle: Boolean
        get() = sp.getBoolean(K_SKIP_GOOGLE, false)
        set(v) = sp.edit().putBoolean(K_SKIP_GOOGLE, v).apply()

    /**
     * Вход Google (ID-токен из Credential Manager): привязать к текущему анонимному аккаунту - uid, владелец и запросы
     * сохраняются. Если этот Google уже привязан к другому аккаунту (вход на втором телефоне или после переустановки) -
     * войти в тот аккаунт: видны его запросы, статус владельца проверяется заново.
     */
    @Throws(IOException::class)
    fun signInWithGoogle(googleIdToken: String) = synchronized(ACCOUNT_LOCK) { signInWithGoogleLocked(googleIdToken) }

    private fun signInWithGoogleLocked(googleIdToken: String) {
        val post = "id_token=" + URLEncoder.encode(googleIdToken, "UTF-8") + "&providerId=google.com"
        fun body(link: Boolean): String {
            val o = JSONObject().put("postBody", post).put("requestUri", "http://localhost")
                .put("returnSecureToken", true).put("returnIdpCredential", true)
            if (link) o.put("idToken", token())
            return o.toString()
        }
        // с returnIdpCredential Firebase сообщает «уже привязан» не ошибкой HTTP, а ответом 200 без idToken
        // (errorMessage = FEDERATED_USER_ID_ALREADY_LINKED); раньше это падало JSONException: No value for idToken
        val linked = try {
            http("POST", "$SIGN_IN_IDP?key=$API_KEY", body(link = true), null)
        } catch (e: HttpError) {
            if (!e.body.contains("FEDERATED_USER_ID_ALREADY_LINKED")) throw e
            null
        }
        val r = if (linked != null && linked.has("idToken")) linked else {
            linked?.let { if (!alreadyLinked(it)) throw IOException("signInWithIdp: ${it.optString("errorMessage").ifEmpty { "нет idToken" }}") }
            AppLog.i("поддержка: этот Google уже у другого аккаунта, вхожу в него", true)
            val other = http("POST", "$SIGN_IN_IDP?key=$API_KEY", body(link = false), null)
            if (!other.has("idToken")) throw IOException("signInWithIdp: ${other.optString("errorMessage").ifEmpty { "нет idToken" }}")
            isOwner = false
            other
        }
        store(r.getString("idToken"), r.getString("refreshToken"), r.getString("localId"), r.optString("expiresIn", "3600"))
        sp.edit().putString(K_G_EMAIL, r.optString("email")).putString(K_G_NAME, r.optString("displayName"))
            .putBoolean(K_SENT, true).apply()
        AppLog.i("поддержка: вход Google выполнен", true)
    }

    private fun store(id: String, refresh: String, uid: String, expiresIn: String): String {
        sp.edit().putString(K_ID_TOKEN, id).putString(K_REFRESH, refresh).putString(K_UID, uid)
            .putLong(K_EXPIRES, System.currentTimeMillis() + (expiresIn.toLongOrNull() ?: 3600L) * 1000L).apply()
        return id
    }

    // ---------------- клиент ----------------

    /** Новый запрос; true = записан. */
    @Throws(IOException::class)
    fun send(name: String, phone: String, car: String, app: String, text: String, report: String) {
        val t = token()
        val id = UUID.randomUUID().toString().replace("-", "").take(20)
        val fields = JSONObject()
            .put("uid", sv(uid!!)).put("name", sv(name.take(80))).put("phone", sv(phone.take(30)))
            .put("car", sv(car.take(120))).put("app", sv(app.take(40))).put("text", sv(text.take(2000)))
            .put("report", sv(report.take(MAX_REPORT))).put("status", sv("new"))
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOC_ROOT/requests/$id").put("fields", fields))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "createdAt").put("setToServerValue", "REQUEST_TIME")))
            .put("currentDocument", JSONObject().put("exists", false))
        http("POST", "$BASE:commit", JSONObject().put("writes", JSONArray().put(write)).toString(), t)
        sp.edit().putBoolean(K_SENT, true).apply()
    }

    /** Свои запросы, новые сверху. */
    @Throws(IOException::class)
    fun mine(): List<Request> {
        val t = token()
        val q = JSONObject().put("structuredQuery", JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "requests")))
            .put("where", JSONObject().put("fieldFilter", JSONObject()
                .put("field", JSONObject().put("fieldPath", "uid")).put("op", "EQUAL").put("value", sv(uid!!)))))
        return parseQuery(httpArray("$DOC_BASE:runQuery", q.toString(), t)).sortedByDescending { it.createdAt }
    }

    /**
     * HOG CarLink: отпечаток незнакомой ГУ в общую базу (carprints/{uid}_{key}; запись или замена своей).
     * [o] - запись очереди [CarPrints]. Вызывать только с согласия человека: token() заводит анонимный аккаунт.
     */
    @Throws(IOException::class)
    fun sendCarPrint(o: JSONObject, app: String) {
        val t = token()
        val key = o.getString("key")
        val fields = JSONObject().put("uid", sv(uid!!)).put("key", sv(key)).put("app", sv(app.take(40)))
        for (f in listOf("manufacturer", "model", "product", "board", "channel")) fields.put(f, sv(o.optString(f).take(80)))
        fields.put("chosen", sv(o.optString("chosen").take(40)))
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOC_ROOT/carprints/${uid!!}_$key").put("fields", fields))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "seenAt").put("setToServerValue", "REQUEST_TIME")))
        http("POST", "$BASE:commit", JSONObject().put("writes", JSONArray().put(write)).toString(), t)
    }

    /**
     * HOG CarLink: отметка «последнее использование» (seen/{uid}): e-mail Google, версия, время сервера.
     * Только для вошедшего через Google - правила сверяют e-mail с токеном. Раз в день, см. [UsageSeen].
     */
    @Throws(IOException::class)
    fun sendSeen(app: String) {
        val email = googleEmail
        if (email.isBlank()) return
        val t = token()
        val fields = JSONObject().put("email", sv(email.take(120))).put("app", sv(app.take(40)))
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOC_ROOT/seen/${uid!!}").put("fields", fields))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "seenAt").put("setToServerValue", "REQUEST_TIME")))
        http("POST", "$BASE:commit", JSONObject().put("writes", JSONArray().put(write)).toString(), t)
    }

    /**
     * HOG CarLink (ADR 0093): отчёт о неудачной связи с машиной, connectIssues/{id} - только создание. [fields] - готовые
     * поля без uid, email и at (их ставит этот метод: uid токена, почта аккаунта, время сервера). Id документа -
     * attemptId-kind: повтор после потерянного ответа не создаёт второй документ (exists:false -> 400, выбрасывается).
     */
    @Throws(IOException::class)
    fun sendConnectIssue(fields: Map<String, Any>) {
        val t = token()
        val f = JSONObject()
        for ((k, v) in fields) f.put(k, when (v) {
            is Boolean -> JSONObject().put("booleanValue", v)
            is Int, is Long -> JSONObject().put("integerValue", v.toString())
            else -> sv(v.toString())
        })
        f.put("uid", sv(uid!!))
        f.put("email", sv(accountEmail.trim().takeIf { emailOk(it) } ?: ""))
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOC_ROOT/connectIssues/${fields["attemptId"]}-${fields["kind"]}").put("fields", f))
            .put("currentDocument", JSONObject().put("exists", false))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "at").put("setToServerValue", "REQUEST_TIME")))
        http("POST", "$BASE:commit", JSONObject().put("writes", JSONArray().put(write)).toString(), t)
    }

    /**
     * HOG CarLink (ADR 0091): profiles/{uid} - почта (Google или введённая), проверена ли она, телефон по желанию, версия,
     * бренд сборки и время сервера. Раз в день и после изменения почты/телефона, см. [UsageSeen]. Ни места, ни машины.
     */
    @Throws(IOException::class)
    fun sendProfile(app: String, brand: String) {
        val email = accountEmail
        if (email.isBlank()) return
        val t = token()
        val verified = googleEmail.isNotBlank()
        val fields = JSONObject().put("email", sv(email.take(120))).put("verified", JSONObject().put("booleanValue", verified))
            .put("phone", sv(phone.take(20))).put("app", sv(app.take(40))).put("brand", sv(brand.take(30)))
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOC_ROOT/profiles/${uid!!}").put("fields", fields))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "seenAt").put("setToServerValue", "REQUEST_TIME")))
        http("POST", "$BASE:commit", JSONObject().put("writes", JSONArray().put(write)).toString(), t)
    }

    // ---------------- владелец ----------------

    /** Ввести код владельца. true = этот телефон теперь владелец. */
    @Throws(IOException::class)
    fun claimOwner(code: String): Boolean {
        val t = token()
        val fields = JSONObject().put("code", sv(code)).put("at", JSONObject().put("timestampValue", rfc3339(Date())))
        return try {
            http("PATCH", "$DOC_BASE/owners/${uid!!}", JSONObject().put("fields", fields).toString(), t)
            isOwner = true
            true
        } catch (e: HttpError) {
            if (e.code == 403) false else throw e
        }
    }

    /** Проверить, что запись владельца на месте (после переустановки uid другой - нужен код снова). */
    @Throws(IOException::class)
    fun checkOwner(): Boolean {
        val t = token()
        val ok = try {
            http("GET", "$DOC_BASE/owners/${uid!!}", null, t)
            true
        } catch (e: HttpError) {
            if (e.code == 403 || e.code == 404) false else throw e
        }
        isOwner = ok
        return ok
    }

    /** Все запросы, новые сверху (только владелец). */
    @Throws(IOException::class)
    fun all(limit: Int = 100): List<Request> {
        val t = token()
        val q = JSONObject().put("structuredQuery", JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "requests")))
            .put("orderBy", JSONArray().put(JSONObject().put("field", JSONObject().put("fieldPath", "createdAt")).put("direction", "DESCENDING")))
            .put("limit", limit))
        return parseQuery(httpArray("$DOC_BASE:runQuery", q.toString(), t))
    }

    @Throws(IOException::class)
    fun reply(id: String, text: String, status: String = "answered") {
        val t = token()
        val fields = JSONObject().put("reply", sv(text.take(2000))).put("status", sv(status))
            .put("repliedAt", JSONObject().put("timestampValue", rfc3339(Date())))
        val mask = listOf("reply", "repliedAt", "status").joinToString("&") { "updateMask.fieldPaths=$it" }
        http("PATCH", "$DOC_BASE/requests/$id?$mask", JSONObject().put("fields", fields).toString(), t)
    }

    @Throws(IOException::class)
    fun delete(id: String) {
        http("DELETE", "$DOC_BASE/requests/$id", null, token())
    }

    // ---------------- лицензия (сборка продавца) ----------------

    data class License(
        val uid: String,
        val email: String,
        val name: String,
        val brand: String,
        val model: String,
        val status: String,
        val createdAt: String,
        /** Окончание подписки, мс; 0 - нет. */
        val expiresAt: Long,
    )

    /** Лицензия этого телефона по последней проверке (кэш на случай, когда сети нет). */
    val cachedLicenseStatus: String get() = sp.getString(K_LIC_STATUS, "") ?: ""
    val cachedLicenseExpires: Long get() = sp.getLong(K_LIC_EXP, 0L)
    val cachedLicenseUid: String get() = sp.getString(K_LIC_UID, "") ?: ""

    fun clearLicense() = sp.edit().remove(K_LIC_STATUS).remove(K_LIC_EXP).remove(K_LIC_UID).remove(K_LIC_CHECKED).apply()

    /** Когда лицензия последний раз сверялась с сервером (мс). */
    val cachedLicenseCheckedAt: Long get() = sp.getLong(K_LIC_CHECKED, 0L)

    private fun cache(l: License) =
        sp.edit().putString(K_LIC_STATUS, l.status).putLong(K_LIC_EXP, l.expiresAt).putString(K_LIC_UID, l.uid)
            .putLong(K_LIC_CHECKED, System.currentTimeMillis()).apply()

    /** Условия продавца (sellers/{brand}): автоодобрение и срок подписки в днях. Нет записи - вручную, 0 дней. */
    @Throws(IOException::class)
    fun seller(brand: String): Pair<Boolean, Int> {
        val t = token()
        return try {
            val f = http("GET", "$DOC_BASE/sellers/$brand", null, t).optJSONObject("fields")
            (f?.optJSONObject("autoApprove")?.optBoolean("booleanValue") == true) to
                (f?.optJSONObject("termDays")?.optString("integerValue")?.toIntOrNull() ?: 0)
        } catch (e: HttpError) {
            if (e.code == 404 || e.code == 403) false to 0 else throw e
        }
    }

    /** Своя лицензия с сервера (и в кэш); null - ещё нет. */
    @Throws(IOException::class)
    fun myLicense(): License? {
        val t = token()
        val doc = try {
            http("GET", "$DOC_BASE/licenses/${uid!!}", null, t)
        } catch (e: HttpError) {
            if (e.code == 404) return null else throw e
        }
        return parseLicense(doc).also { cache(it) }
    }

    /**
     * Первая лицензия этого аккаунта. [active] - автоодобрение продавца: подписка на [termDays]
     * дней сразу; иначе - «pending», ждёт владельца. Правила Firestore проверяют и то, и другое.
     */
    @Throws(IOException::class)
    fun createLicense(brand: String, model: String, active: Boolean, termDays: Int): License {
        val t = token()
        val exp = if (active) Licensing.expiryFor(System.currentTimeMillis(), termDays) else 0L
        val fields = JSONObject().put("email", sv(accountEmail.take(120))).put("name", sv(googleName.take(80))).put("brand", sv(brand))
            .put("model", sv(model.take(80))).put("status", sv(if (active) "active" else "pending"))
            .put("expiresAt", JSONObject().put("timestampValue", rfc3339(Date(exp))))
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOC_ROOT/licenses/${uid!!}").put("fields", fields))
            .put("updateTransforms", JSONArray().put(JSONObject().put("fieldPath", "createdAt").put("setToServerValue", "REQUEST_TIME")))
            .put("currentDocument", JSONObject().put("exists", false))
        http("POST", "$BASE:commit", JSONObject().put("writes", JSONArray().put(write)).toString(), t)
        AppLog.i("лицензия: создана (${if (active) "активна на $termDays дн." else "ждёт одобрения"})", true)
        return myLicense() ?: throw IOException("лицензия не читается после записи")
    }

    /** Все лицензии, новые сверху (только владелец). */
    @Throws(IOException::class)
    fun licenses(limit: Int = 300): List<License> {
        val t = token()
        val q = JSONObject().put("structuredQuery", JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "licenses")))
            .put("orderBy", JSONArray().put(JSONObject().put("field", JSONObject().put("fieldPath", "createdAt")).put("direction", "DESCENDING")))
            .put("limit", limit))
        val arr = httpArray("$DOC_BASE:runQuery", q.toString(), t)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optJSONObject("document") }.map { parseLicense(it) }
    }

    /** Владелец: статус и срок лицензии. */
    @Throws(IOException::class)
    fun setLicense(uid: String, status: String, expiresAt: Long) {
        val fields = JSONObject().put("status", sv(status)).put("expiresAt", JSONObject().put("timestampValue", rfc3339(Date(expiresAt))))
        val mask = listOf("status", "expiresAt").joinToString("&") { "updateMask.fieldPaths=$it" }
        http("PATCH", "$DOC_BASE/licenses/$uid?$mask", JSONObject().put("fields", fields).toString(), token())
    }

    data class Seller(val brand: String, val autoApprove: Boolean, val termDays: Int)

    /** Владелец: все продавцы (sellers). */
    @Throws(IOException::class)
    fun sellers(): List<Seller> {
        val q = JSONObject().put("structuredQuery", JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "sellers"))))
        val arr = httpArray("$DOC_BASE:runQuery", q.toString(), token())
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optJSONObject("document") }.map { d ->
            val f = d.optJSONObject("fields")
            Seller(d.optString("name").substringAfterLast('/'), f?.optJSONObject("autoApprove")?.optBoolean("booleanValue") == true,
                f?.optJSONObject("termDays")?.optString("integerValue")?.toIntOrNull() ?: 0)
        }
    }

    /** Владелец: условия продавца. */
    @Throws(IOException::class)
    fun setSeller(brand: String, autoApprove: Boolean, termDays: Int) {
        val fields = JSONObject().put("autoApprove", JSONObject().put("booleanValue", autoApprove))
            .put("termDays", JSONObject().put("integerValue", termDays.toString()))
        http("PATCH", "$DOC_BASE/sellers/$brand", JSONObject().put("fields", fields).toString(), token())
    }

    // ---------------- сеть ----------------

    class HttpError(val code: Int, val body: String) : IOException("HTTP $code: ${body.take(200)}")

    private fun httpArray(url: String, body: String, token: String): JSONArray = JSONArray(raw("POST", url, body, token, false))

    private fun http(method: String, url: String, body: String?, token: String?, form: Boolean = false): JSONObject {
        val s = raw(method, url, body, token, form)
        return if (s.isBlank()) JSONObject() else JSONObject(s)
    }

    /**
     * HOG: до [ATTEMPTS] попыток (пауза 1 с, потом 3 с) - только когда повтор безопасен: сервер сам ответил 429/5xx
     * (запрос не применён) или соединение не установилось (запрос не ушёл). Таймаут чтения не повторяем: запрос мог
     * пройти. Плохая сеть в машине больше не теряет запрос поддержки с первой ошибки (ревью 2026-12-03, п.78).
     */
    private fun raw(method: String, url: String, body: String?, token: String?, form: Boolean): String {
        var attempt = 0
        while (true) {
            try {
                return fakeNet?.invoke(method, url, body) ?: rawOnce(method, url, body, token, form)
            } catch (e: IOException) {
                val again = when (e) {
                    is HttpError -> retryable(e.code)
                    is java.net.ConnectException, is java.net.UnknownHostException, is java.net.NoRouteToHostException -> true
                    else -> false
                }
                if (!again || ++attempt >= ATTEMPTS) throw e
                AppLog.i("поддержка: ${e.javaClass.simpleName} ${(e as? HttpError)?.code ?: ""}, повтор $attempt", false)
                Thread.sleep(if (attempt == 1) 1_000L else 3_000L)
            }
        }
    }

    private fun rawOnce(method: String, url: String, body: String?, token: String?, form: Boolean): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            // PATCH у HttpURLConnection нет: через POST с переопределением метода (Google API его принимают)
            if (method == "PATCH") {
                c.requestMethod = "POST"
                c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            } else {
                c.requestMethod = method
            }
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("Content-Type", if (form) "application/x-www-form-urlencoded" else "application/json; charset=utf-8")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) throw HttpError(code, text)
            return text
        } finally {
            c.disconnect()
        }
    }

    companion object {
        /** Один на процесс: выдача и смена аккаунта Firebase ([token], [signInWithGoogle]). */
        private val ACCOUNT_LOCK = Any()

        /** Ответы securetoken, после которых refresh-токен уже не оживить (только тогда новый анонимный аккаунт). */
        private val DEAD_REFRESH = listOf("TOKEN_EXPIRED", "INVALID_REFRESH_TOKEN", "USER_NOT_FOUND", "USER_DISABLED", "MISSING_REFRESH_TOKEN")

        /** Чистое решение (под тест): ошибка обновления токена окончательная. */
        fun refreshIsDead(code: Int, body: String): Boolean = code == 400 && DEAD_REFRESH.any { body.contains(it) }

        /** Стоит ли повторить запрос: перегрузка или сбой сервера (429, 5xx). */
        fun retryable(code: Int): Boolean = code == 429 || code in 500..599
        private const val ATTEMPTS = 3

        const val PROJECT = "hog-carlink"
        /** Ключ Firebase из google-services.json: не секрет, доступ ограничивают правила Firestore. */
        const val API_KEY = "AIzaSyBqRSUQsj0ans4q_p5Bs3X99uEZ8QVLFpQ"
        private const val SIGN_UP = "https://identitytoolkit.googleapis.com/v1/accounts:signUp"
        private const val SECURE_TOKEN = "https://securetoken.googleapis.com/v1/token"
        private const val SIGN_IN_IDP = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp"
        /** OAuth-клиент «Web» проекта hog-carlink (Firebase: Authentication -> Google -> Web SDK configuration). Не секрет. */
        const val GOOGLE_WEB_CLIENT_ID = "30265274156-62atbm23nothts3vljnree5hop4ora87.apps.googleusercontent.com"
        const val DOC_ROOT = "projects/$PROJECT/databases/(default)/documents"
        private const val BASE = "https://firestore.googleapis.com/v1/projects/$PROJECT/databases/(default)/documents"
        private const val DOC_BASE = BASE
        const val MAX_REPORT = 100_000
        private const val TIMEOUT_MS = 15_000
        private const val REFRESH_MARGIN_MS = 5 * 60_000L

        private const val K_ID_TOKEN = "idToken"
        private const val K_REFRESH = "refreshToken"
        private const val K_UID = "uid"
        private const val K_EXPIRES = "expiresAt"
        private const val K_OWNER = "owner"
        private const val K_G_EMAIL = "googleEmail"
        private const val K_G_NAME = "googleName"
        private const val K_OWNER_SEEN = "ownerSeen"
        private const val K_REPLY_SEEN = "replySeen:"
        private const val K_SENT = "sent"
        private const val K_LIC_STATUS = "licStatus"
        private const val K_LIC_EXP = "licExpires"
        private const val K_LIC_UID = "licUid"
        private const val K_SKIP_GOOGLE = "skipGoogle"
        private const val K_C_EMAIL = "contactEmail"
        private const val K_PHONE = "phone"
        private const val K_PHONE_ASKED = "phoneAsked"
        private const val K_PHONE_PENDING = "phonePending"

        /** Чистая проверка (под тест): похоже на почту - одно @, точка в домене, без пробелов, до 120 знаков. */
        fun emailOk(s: String): Boolean = s.trim().let { it.length in 6..120 && Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$").matches(it) }

        /** Чистая проверка (под тест): телефон по желанию - пусто или 7-15 цифр, допускаются +, пробелы и дефисы. */
        fun phoneOk(s: String): Boolean = normPhone(s).let { it.isEmpty() || (it.length <= 20 && Regex("^\\+?[0-9 -]+$").matches(it) && it.count(Char::isDigit) in 7..15) }

        /** Чистая (под тест): арабские и персидские цифры - в ASCII, скобки, точки и косые черты с клавиатуры номера - прочь. */
        fun normPhone(s: String): String = buildString {
            for (ch in s.trim()) when (ch) {
                in '\u0660'..'\u0669' -> append('0' + (ch - '\u0660'))
                in '\u06F0'..'\u06F9' -> append('0' + (ch - '\u06F0'))
                '(', ')', '.', '/' -> {}
                else -> append(ch)
            }
        }.trim()
        private const val K_LIC_CHECKED = "licChecked"

        fun sv(s: String): JSONObject = JSONObject().put("stringValue", s)

        /** Ответ signInWithIdp при привязке: этот Google уже у другого аккаунта Firebase - войти в тот без привязки. */
        fun alreadyLinked(r: JSONObject): Boolean = !r.has("idToken") &&
            (r.optString("errorMessage").contains("FEDERATED_USER_ID_ALREADY_LINKED") || r.optBoolean("needConfirmation"))

        fun rfc3339(d: Date): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(d)

        /** Значение поля Firestore как строка (stringValue / timestampValue), иначе "". */
        fun field(fields: JSONObject?, name: String): String {
            val v = fields?.optJSONObject(name) ?: return ""
            return v.optString("stringValue", v.optString("timestampValue", ""))
        }

        fun parseLicense(doc: JSONObject): License {
            val f = doc.optJSONObject("fields")
            return License(
                uid = doc.optString("name").substringAfterLast('/'), email = field(f, "email"), name = field(f, "name"),
                brand = field(f, "brand"), model = field(f, "model"), status = field(f, "status"),
                createdAt = field(f, "createdAt"), expiresAt = parseTime(field(f, "expiresAt")),
            )
        }

        /** RFC 3339 из Firestore («2026-11-15T10:00:00Z», с долями секунды или без) -> мс; не разобрать - 0. */
        fun parseTime(s: String): Long {
            if (s.isBlank()) return 0L
            val base = s.substringBefore('.').removeSuffix("Z")
            return try {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(base)?.time ?: 0L
            } catch (_: Exception) {
                0L
            }
        }

        /** Ответ runQuery: элементы без document (пустой результат) пропускаются. */
        fun parseQuery(arr: JSONArray): List<Request> {
            val out = ArrayList<Request>()
            for (i in 0 until arr.length()) {
                val doc = arr.optJSONObject(i)?.optJSONObject("document") ?: continue
                val f = doc.optJSONObject("fields")
                out += Request(
                    id = doc.optString("name").substringAfterLast('/'),
                    uid = field(f, "uid"), name = field(f, "name"), phone = field(f, "phone"), car = field(f, "car"),
                    app = field(f, "app"), text = field(f, "text"), report = field(f, "report"),
                    status = field(f, "status"), createdAt = field(f, "createdAt"),
                    reply = field(f, "reply"), repliedAt = field(f, "repliedAt"),
                )
            }
            return out
        }
    }
}
