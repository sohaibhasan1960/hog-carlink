package com.yegorkapomidorka.headswap.quran

/**
 * HOG CarLink: страницы мусхафа Медины (604) для плана заучивания. Границы страниц - по тексту Хафс 3.0 Комплекса
 * короля Фахда (разрывы страниц его документа, ADR 0078); джузы и число аятов - метаданные Tanzil (quran-data.js 1.0,
 * CC BY 3.0, tanzil.net). Закодированы как сура * 1000 + аят. Аудио по аятам - everyayah.com.
 */
object QuranPages {
    const val PAGES = 604

    /** Первый аят каждой страницы (1..604) и страж 115001 после последней. */
    private val START = intArrayOf(
        1001, 2001, 2006, 2017, 2025, 2030, 2038, 2049, 2058, 2062, 2070, 2077, 2084, 2089, 2094,
        2102, 2106, 2113, 2120, 2127, 2135, 2142, 2146, 2154, 2164, 2170, 2177, 2182, 2187, 2191,
        2197, 2203, 2211, 2216, 2220, 2225, 2231, 2234, 2238, 2246, 2249, 2253, 2257, 2260, 2265,
        2270, 2275, 2282, 2283, 3001, 3010, 3016, 3023, 3030, 3038, 3046, 3053, 3062, 3071, 3078,
        3084, 3092, 3101, 3109, 3116, 3122, 3133, 3141, 3149, 3154, 3158, 3166, 3174, 3181, 3187,
        3195, 4001, 4007, 4012, 4015, 4020, 4024, 4027, 4034, 4038, 4045, 4052, 4060, 4066, 4075,
        4080, 4087, 4092, 4095, 4102, 4106, 4114, 4122, 4128, 4135, 4141, 4148, 4155, 4163, 4171,
        4176, 5003, 5006, 5010, 5014, 5018, 5024, 5032, 5037, 5042, 5046, 5051, 5058, 5065, 5071,
        5078, 5084, 5091, 5096, 5104, 5109, 5114, 6001, 6009, 6019, 6028, 6036, 6045, 6053, 6060,
        6069, 6074, 6082, 6091, 6095, 6102, 6111, 6119, 6125, 6131, 6138, 6143, 6147, 6152, 6158,
        7001, 7012, 7023, 7031, 7038, 7044, 7052, 7058, 7068, 7074, 7082, 7088, 7096, 7105, 7121,
        7131, 7138, 7144, 7150, 7156, 7160, 7164, 7171, 7179, 7188, 7196, 8001, 8009, 8017, 8026,
        8034, 8041, 8046, 8053, 8062, 8070, 9001, 9007, 9014, 9021, 9027, 9032, 9037, 9041, 9048,
        9055, 9062, 9069, 9073, 9080, 9087, 9094, 9100, 9107, 9112, 9118, 9123, 10001, 10007, 10015,
        10021, 10026, 10034, 10043, 10054, 10062, 10071, 10079, 10089, 10098, 10107, 11006, 11013, 11020, 11029,
        11038, 11046, 11054, 11063, 11072, 11082, 11089, 11098, 11109, 11118, 12005, 12015, 12023, 12031, 12038,
        12044, 12053, 12064, 12070, 12079, 12087, 12096, 12104, 13001, 13006, 13014, 13019, 13029, 13035, 13043,
        14006, 14011, 14019, 14025, 14034, 14043, 15001, 15016, 15032, 15052, 15071, 15091, 16007, 16015, 16027,
        16035, 16043, 16055, 16065, 16073, 16080, 16088, 16094, 16103, 16111, 16119, 17001, 17008, 17018, 17028,
        17039, 17050, 17059, 17067, 17076, 17087, 17097, 17105, 18005, 18016, 18021, 18028, 18035, 18046, 18054,
        18062, 18075, 18084, 18098, 19001, 19012, 19026, 19039, 19052, 19065, 19077, 19096, 20013, 20038, 20052,
        20065, 20077, 20088, 20099, 20114, 20126, 21001, 21011, 21025, 21036, 21045, 21058, 21073, 21082, 21091,
        21102, 22001, 22006, 22016, 22024, 22031, 22039, 22047, 22056, 22065, 22073, 23001, 23018, 23028, 23043,
        23060, 23075, 23090, 23105, 24001, 24011, 24021, 24028, 24032, 24037, 24044, 24054, 24059, 24062, 25003,
        25012, 25021, 25033, 25044, 25056, 25068, 26001, 26020, 26040, 26061, 26084, 26112, 26137, 26160, 26184,
        26207, 27001, 27014, 27023, 27036, 27045, 27056, 27064, 27077, 27089, 28006, 28014, 28022, 28029, 28036,
        28044, 28051, 28060, 28071, 28078, 28085, 29007, 29015, 29024, 29031, 29039, 29046, 29053, 29064, 30006,
        30016, 30025, 30033, 30042, 30051, 31001, 31012, 31020, 31029, 32001, 32012, 32021, 33001, 33007, 33016,
        33023, 33031, 33036, 33044, 33051, 33055, 33063, 34001, 34008, 34015, 34023, 34032, 34040, 34049, 35004,
        35012, 35019, 35031, 35039, 35045, 36013, 36028, 36041, 36055, 36071, 37001, 37025, 37052, 37077, 37103,
        37127, 37154, 38001, 38017, 38027, 38043, 38062, 38084, 39006, 39011, 39022, 39032, 39041, 39048, 39057,
        39068, 39075, 40008, 40017, 40026, 40034, 40041, 40050, 40059, 40067, 40078, 41001, 41012, 41021, 41030,
        41039, 41047, 42001, 42011, 42016, 42023, 42032, 42045, 42052, 43011, 43023, 43034, 43048, 43061, 43074,
        44001, 44019, 44040, 45001, 45014, 45023, 45033, 46006, 46015, 46021, 46029, 47001, 47012, 47020, 47030,
        48001, 48010, 48016, 48024, 48029, 49005, 49012, 50001, 50016, 50036, 51007, 51031, 51052, 52015, 52032,
        53001, 53027, 53045, 54007, 54028, 54050, 55019, 55042, 55070, 56017, 56051, 56077, 57004, 57012, 57019,
        57025, 58001, 58007, 58012, 58022, 59004, 59010, 59017, 60001, 60006, 60012, 61006, 62001, 62009, 63005,
        64001, 64010, 65001, 65006, 66001, 66008, 67001, 67013, 67027, 68017, 68043, 69009, 69036, 70011, 70041,
        71011, 72001, 72014, 73001, 73020, 74019, 74048, 75020, 76006, 76026, 77020, 78001, 78031, 79017, 80001,
        80041, 82001, 83005, 83034, 84025, 86001, 87011, 88023, 89023, 90019, 92010, 94003, 96013, 98006, 100006,
        103001, 106001, 109001, 112001, 115001,
    )

    /** Число аятов в каждой суре (1..114). */
    private val AYAHS = intArrayOf(
        7, 286, 200, 176, 120, 165, 206, 75, 129, 109, 123, 111, 43, 52, 99, 128, 111, 110, 98, 135,
        112, 78, 118, 64, 77, 227, 93, 88, 69, 60, 34, 30, 73, 54, 45, 83, 182, 88, 75, 85,
        54, 53, 89, 59, 37, 35, 38, 29, 18, 45, 60, 49, 62, 55, 78, 96, 29, 22, 24, 13,
        14, 11, 11, 18, 12, 12, 30, 52, 52, 44, 28, 28, 20, 56, 40, 31, 50, 40, 46, 42,
        29, 19, 36, 25, 22, 17, 19, 26, 30, 20, 15, 21, 11, 8, 8, 19, 5, 8, 8, 11,
        11, 8, 3, 9, 5, 4, 7, 3, 6, 3, 5, 4, 5, 6,
    )

    /** Первый аят каждого джуза (1..30) и страж. */
    private val JUZ = intArrayOf(
        1001, 2142, 2253, 3093, 4024, 4148, 5082, 6111, 7088, 8041, 9093, 11006, 12053, 15001, 17001,
        18075, 21001, 23001, 25021, 27056, 29046, 33031, 36028, 39032, 41047, 46001, 51031, 58001, 67001, 78001,
        115001,
    )

    fun ayahCount(surah: Int): Int = AYAHS[surah - 1]

    private fun code(surah: Int, ayah: Int) = surah * 1000 + ayah

    /** Аят после данного (сура * 1000 + аят); после 114:6 - страж 115001. */
    private fun next(c: Int): Int {
        val s = c / 1000
        val a = c % 1000
        return if (a < AYAHS[s - 1]) c + 1 else code(s + 1, 1)
    }

    /** Аяты страницы по порядку: сура * 1000 + аят. */
    fun ayahs(page: Int): List<Int> {
        val p = page.coerceIn(1, PAGES)
        val out = ArrayList<Int>()
        var c = START[p - 1]
        val end = START[p]
        while (c != end) {
            out += c
            c = next(c)
        }
        return out
    }

    /** Страница, на которой стоит аят. */
    fun pageOf(surah: Int, ayah: Int): Int {
        val c = code(surah, ayah)
        var lo = 0
        var hi = PAGES - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (START[mid] <= c) lo = mid else hi = mid - 1
        }
        return lo + 1
    }

    /** Страница, где начинается джуз (1..30): по его первому аяту, а не по первому аяту страницы (ADR 0082). */
    fun juzStartPage(juz: Int): Int {
        val c = JUZ[juz.coerceIn(1, 30) - 1]
        return pageOf(c / 1000, c % 1000)
    }

    /** Джуз (1..30) по первому аяту страницы. */
    fun juzOf(page: Int): Int {
        val c = START[page.coerceIn(1, PAGES) - 1]
        return (1..30).last { JUZ[it - 1] <= c }
    }

    /** Суры на странице (по порядку, без повторов). */
    fun surahs(page: Int): List<Int> = ayahs(page).map { it / 1000 }.distinct()

    /**
     * Файлы everyayah для страницы: SSSAAA.mp3 по порядку. Перед первым аятом суры (кроме аль-Фатихи, где басмала -
     * сам аят 1, и ат-Таубы без басмалы) - басмала 001001, как в мусхафе.
     */
    fun files(page: Int): List<String> {
        val out = ArrayList<String>()
        for (c in ayahs(page)) {
            val s = c / 1000
            val a = c % 1000
            if (a == 1 && s != 1 && s != 9) out += BASMALA
            out += String.format(java.util.Locale.US, "%03d%03d.mp3", s, a)
        }
        return out
    }

    const val BASMALA = "001001.mp3"
    const val SERVER = "https://everyayah.com/data/"

    /** Аудио «по аятам» для заучивания: папка everyayah.com. Чтецы проверены запросом 114006.mp3 (2026-11-10). */
    enum class Voice(val nameAr: String, val nameEn: String, val folder: String) {
        HUSARY_MUALLIM("الحصري (المصحف المعلّم)", "Al-Husary (teaching)", "Husary_Muallim_128kbps"),
        HUSARY("محمود خليل الحصري", "Mahmoud Khalil Al-Husary", "Husary_128kbps"),
        MINSHAWI("محمد صديق المنشاوي", "Mohamed Siddiq Al-Minshawi", "Minshawy_Murattal_128kbps"),
        ALAFASY("مشاري العفاسي", "Mishary Alafasy", "Alafasy_128kbps"),
        ABDULBASIT("عبدالباسط عبدالصمد", "Abdulbasit Abdulsamad", "Abdul_Basit_Murattal_192kbps"),
        SUDAIS("عبدالرحمن السديس", "Abdulrahman Al-Sudais", "Abdurrahmaan_As-Sudais_192kbps"),
        SHURAIM("سعود الشريم", "Saud Al-Shuraim", "Saood_ash-Shuraym_128kbps"),
        MUAIQLY("ماهر المعيقلي", "Maher Al-Muaiqly", "MaherAlMuaiqly128kbps"),
        DOSARI("ياسر الدوسري", "Yasser Al-Dosari", "Yasser_Ad-Dussary_128kbps"),
        QATAMI("ناصر القطامي", "Nasser Al-Qatami", "Nasser_Alqatami_128kbps"),
        AJMI("أحمد بن علي العجمي", "Ahmad Al-Ajmi", "Ahmed_ibn_Ali_al-Ajamy_128kbps_ketaballah.net"),
        GHAMDI("سعد الغامدي", "Saad Al-Ghamdi", "Ghamadi_40kbps"),
        SHATRI("أبو بكر الشاطري", "Abu Bakr Al-Shatri", "Abu_Bakr_Ash-Shaatree_128kbps"),
        FARES("فارس عباد", "Fares Abbad", "Fares_Abbad_64kbps"),
        JUHANI("عبدالله عواد الجهني", "Abdullah Al-Juhani", "Abdullaah_3awwaad_Al-Juhaynee_128kbps"),
        AYYUB("محمد أيوب", "Muhammad Ayyub", "Muhammad_Ayyoub_128kbps"),
        ALI_JABER("علي جابر", "Ali Jaber", "Ali_Jaber_64kbps"),
        JIBREEL("محمد جبريل", "Muhammad Jibreel", "Muhammad_Jibreel_128kbps"),
        RIFAI("هاني الرفاعي", "Hani Ar-Rifai", "Hani_Rifai_192kbps"),
        BASFAR("عبدالله بصفر", "Abdullah Basfar", "Abdullah_Basfar_192kbps"),
        BUKHATIR("صلاح بو خاطر", "Salah Bukhatir", "Salaah_AbdulRahman_Bukhatir_128kbps"),
        TABLAWI("محمد الطبلاوي", "Muhammad Al-Tablawi", "Mohammad_al_Tablaway_128kbps"),
        NAUINA("أحمد نعينع", "Ahmad Nauina", "Ahmed_Neana_128kbps"),
        QASIM("عبدالمحسن القاسم", "Abdulmohsen Al-Qasim", "Muhsin_Al_Qasim_192kbps"),
        ALAQMI("أكرم العلاقمي", "Akram Al-Alaqmi", "Akram_AlAlaqimy_128kbps"),
        SAHL("سهل ياسين", "Sahl Yassin", "Sahl_Yassin_128kbps"),
        SOUISSI("علي حجاج السويسي", "Ali Hajjaj Al-Souissi", "Ali_Hajjaj_AlSuesy_128kbps");

        fun url(file: String): String = SERVER + folder + "/" + file

        companion object {
            /** Тот же чтец, что выбран для сур, если у него есть запись по аятам; иначе - «المعلّم». */
            fun forReciter(r: Quran.Reciter): Voice = values().firstOrNull { it.name == r.name } ?: HUSARY_MUALLIM
        }
    }

    /** Один файл очереди: страница, номер повтора (с 1), файл everyayah, аят (сура * 1000 + аят; 0 - басмала). */
    data class Item(val page: Int, val rep: Int, val file: String, val ayah: Int)

    /** Элементы страницы по порядку, с басмалой перед началом суры ([files]). */
    private fun items(page: Int, rep: Int, ayahRepeat: Int = 1): List<Item> {
        val out = ArrayList<Item>()
        for (c in ayahs(page)) {
            val s = c / 1000
            val a = c % 1000
            if (a == 1 && s != 1 && s != 9) out += Item(page, rep, BASMALA, 0)
            val item = Item(page, rep, String.format(java.util.Locale.US, "%03d%03d.mp3", s, a), c)
            repeat(ayahRepeat.coerceAtLeast(1)) { out += item }
        }
        return out
    }

    /**
     * Очередь заучивания: [pages] страниц начиная с [start], каждая [repeat] раз подряд (страница целиком, потом
     * повтор). [repeat] = 0 - «без конца»: одна страница, плеер крутит её по кругу. За 604-й страницей не идём.
     */
    fun queue(start: Int, pages: Int, repeat: Int, ayahRepeat: Int = 1): List<Item> {
        val first = start.coerceIn(1, PAGES)
        if (repeat == 0) return items(first, 1, ayahRepeat)
        val last = (first + pages.coerceAtLeast(1) - 1).coerceAtMost(PAGES)
        val out = ArrayList<Item>()
        for (p in first..last) for (r in 1..repeat) out += items(p, r, ayahRepeat)
        return out
    }

    /** HOG (05 R12): страницы повторения перед новой страницей плана - каждая по разу, повтор 0 (не повтор плана). */
    fun reviewQueue(pages: List<Int>): List<Item> = pages.filter { it in 1..PAGES }.flatMap { items(it, 0) }

    /** Индекс первого элемента того же повтора той же страницы («назад» - в начало повтора). */
    fun blockStart(queue: List<Item>, index: Int): Int {
        if (queue.isEmpty()) return 0
        val i = index.coerceIn(0, queue.size - 1)
        val cur = queue[i]
        var j = i
        while (j > 0 && queue[j - 1].page == cur.page && queue[j - 1].rep == cur.rep) j--
        return j
    }

    /** Повторы страницы на выбор; 0 - без конца (пока не нажать «стоп» или «следующая»). */
    val REPEATS = intArrayOf(1, 3, 5, 7, 10, 20, 0)

    /** Повтор каждого аята подряд (как «тكرار الآية» в приложениях для заучивания). */
    val AYAH_REPEATS = intArrayOf(1, 2, 3, 5, 7, 10)
}
