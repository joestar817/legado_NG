package io.legado.app.help.ai

import com.google.gson.annotations.SerializedName

internal data class AiPurifyInput(
    @SerializedName("id") val id: Int,
    @SerializedName("input") val input: String,
    @SerializedName("before") val before: String? = null,
    @SerializedName("after") val after: String? = null,
    @Transient val wholeParagraph: Boolean = true,
)

internal data class AiPurifyRuleCandidate(
    @SerializedName(value = "id", alternate = ["i"]) val id: Int,
    @SerializedName(value = "type", alternate = ["t"]) val type: String?,
    @SerializedName(value = "old", alternate = ["o"]) val old: String?,
    @SerializedName(value = "new", alternate = ["n"]) val new: String?,
)

internal data class AiPurifyEdit(
    @SerializedName("id") val id: Int,
    @SerializedName("start") val start: Int,
    @SerializedName("old") val old: String,
    @SerializedName("new") val new: String,
    @SerializedName("type") val type: String,
) {
    val end: Int get() = start + old.length
}

internal data class AiPurifyPlan(
    val accepted: List<AiPurifyEdit>,
    val reviewIds: Set<Int>,
    val tickets: List<AiPurifyReviewTicket>,
    val supported: List<AiPurifyEdit>,
    val sourceFacts: List<AiPurifyEdit> = emptyList(),
    val drafts: List<AiPurifyRuleCandidate> = emptyList(),
    val labeledBookCodes: Set<AiPurifyEdit> = emptySet(),
    val identityChecks: Map<AiPurifyEdit, AiPurifyIdentityContext> = emptyMap(),
)

internal data class AiPurifyWordingCheck(
    val edit: AiPurifyEdit,
    val requiresHomophone: Boolean,
)

private fun AiPurifyEdit.sameChange(other: AiPurifyEdit): Boolean =
    id == other.id && start == other.start && old == other.old && new == other.new

internal fun AiPurifyEdit.overlaps(other: AiPurifyEdit): Boolean =
    id == other.id && start < other.end && other.start < end

private data class ReviewedEdit(
    val edit: AiPurifyEdit,
    val explicitTypo: Boolean,
    val ticketed: Boolean,
)

/** Validates the specific occurrence in the model input, with whitespace and context left intact. */
internal object AiPurifyEdits {
    private const val HAN = """\p{sc=Han}"""
    private const val DIGIT = """0-9０-９一二三四五六七八九十百千万两零〇壹贰叁肆伍陆柒捌玖"""
    private const val ENCLOSED = """\u2460-\u249b\u3220-\u3229"""
    private const val PINYIN_NUMBER = "(?:ling|lin|yi|er|san|si|wu|liu|qi|ba|jiu)"
    private val leadingAd = Regex(
        """^(?:本书由.{0,24}(?:整理|发布)|资源来自于?网络|小说资源版权|下载后.{0,8}删除|""" +
            """更多全网小说|免费提取|本群免费|(?:中转群|小说群|QQ群|群号|发文件群)\s*[0-9０-９:：—\[]|""" +
            """【[^】]*(?:外群|中转群|小说群)[^】]*】)""",
        RegexOption.IGNORE_CASE,
    )
    private val promotion = Regex("""(?:搜索\s*[qｑ][uＵｕ][nＮｎ]|[qｑ][uＵｕ][nＮｎ]\s*[:：]|小说群|中转群|QQ群|群号|加群|群内少广告|下载后.{0,8}删除)""", RegexOption.IGNORE_CASE)
    private val boundedPromotion = Regex("""(?=([—─])([^—─\n]+)\1)""")
    private val structural = Regex(
        """[—─━=~～＿_＊*－\-]{2,}|[#＃][^#＃\n]+[#＃]|[ぁ-ヿ]+(?:[（(][A-Za-z ]+[）)])?|<[^>\n]+>|\uFFFC""",
    )
    private val namedRedaction = Regex("""(?<=$HAN)[■□●○＊*×ＸX]{1,6}(?=$HAN)""")
    private val redactionMention = Regex("""(?:打码|涂黑|消音|姓名隐去|隐去名字)""")
    private val completeAcquisition = Regex("""^(?:获得|得到|拿到|赚到|收获)$HAN""")
    private val quantity = Regex(
        """(?:将近|接近|大约|近乎|不足|不到|不满|超过|至少|至多|约|近)?[$DIGIT]+(?:年|岁|月|天|日|里|米|分钟|小时|次|个|条|只|人|棵|章|份|号|块|点|贤弟|公子)""",
    )
    private val plainNumeral = Regex("""[$DIGIT]+""")
    private const val decimalFigure = """[0-9０-９]+(?:[.．][0-9０-９]+)?"""
    private val writtenProportion = Regex(
        """$decimalFigure(?:[ \t　]*[%％‰‱]|(?:[ \t　]*[:：∶][ \t　]*$decimalFigure)+)""",
    )
    private val numericNotation = Regex(
        """[0-9０-９]+(?:[.．][0-9０-９]+)?(?:\s*[-–~～－至到]\s*[0-9０-９]+(?:[.．][0-9０-９]+)?|""" +
            """(?:[、，,][0-9０-９]+)+)|[0-9０-９]+(?:[.．][0-9０-９]+)+|""" +
            """(?:大概是|极限为|总量为|总数为|总共|一共|普通人是|极端是|平均(?:值)?(?:大概|大约|约)?[为是在])\s*[0-9０-９]+(?=[。！？、，；,.!?;"”]|$)""",
    )
    private val numericComparison = Regex(
        """$decimalFigure(?:[ \t　]*(?:[<>＜＞≤≥]=?)[ \t　]*$decimalFigure){2,}""",
    )
    private val measuredPrecision = Regex("""(?:精确|准确|细化)到[ 　\t]*($decimalFigure)""")
    private val parenthesizedMeasurement = Regex(
        """[（(][ 　\t]*(?:(?:大约|约|近)[ 　\t]*)?[-−－+＋]?$decimalFigure""" +
            """(?:[ 　\t]*[-–~～－至到][ 　\t]*[-−－+＋]?$decimalFigure)?[ 　\t]*""" +
            """(?:mm|cm|km|m[²³]?|mg|kg|g|°[CF]|℃|℉|千米|公里|厘米|毫米|米|克|千克|公斤)[ 　\t]*[）)]""",
        RegexOption.IGNORE_CASE,
    )
    private val wordStartingWithUnit = Regex("""^(?:天空|天色|天际|天边|天幕|年纪|年龄|月亮|月色|日光|日暮)""")
    private val countedAnimal = Regex("""[鹿牛羊马猪象驴驼熊狼狮虎]$decimalFigure[头頭](?=[，,。；、])""")
    private val displayNotation = Regex("""(?i)(?:[248]k|[23]d)(?=蓝光|分辨率|影像|建模|画面|渲染|模型|屏幕|纹理)""")
    private val measuredValue = Regex("""(?:[仍还]是|(?:原先|原本|起初)(?:是|为))\s*([0-9０-９]+|零)(?=的(?:数字|数值|读数|分数|计数))""")
    private val scoreNotation = Regex("""(?:满分|得分|评分)\s*[0-9０-９]+(?:[.．][0-9０-９]+)?(?=分)""")
    private val scoreQuestion = Regex("""(?:是|才|考了|得了)[ 　\t]*${decimalFigure}分(?=[吗吧呢？?！])""")
    private val writtenZeroCount = Regex("""(?:写(?:得|不)?下|写(?:得|不)?出|少了|多了)[$DIGIT]+个[零〇0０](?=[，,。！？])""")
    private val partyCount = Regex("""(?:女友|男友|女朋友|男朋友|同伴|队友)[*×＊][2-9２-９](?=(?:甜蜜)?(?:[二三四五六七八九]排|组队|联机))""")
    private val punOnCapturing = Regex("""腐乳""")
    private val accompaniedVerb = Regex("""^(?:端|拿|托|挑|抬|捧|举|提|拎)、?着[各这那一]""")
    private val quotedCrunch = Regex("""[“「『](?:咔[擦嚓]){2,}[”」』]""")
    private val explicitFlavor = Regex("""\p{sc=Han}(味)(?=薯片|饼干|糖果|爆米花|泡面|蛋糕|冰淇淋)""")
    private val hyphenatedNames = Regex("""$HAN{2,10}[-－]$HAN{2,5}[-－]$HAN{2,5}(?=的(?:位置|顺序|组合|站位))""")
    private val spokenCorrection = Regex("""^[，,]咳[，,]""")
    private val repeatedAction = Regex("""($HAN{1,5}[着了])(又)\1""")
    private val emphaticDenial = Regex("""还(真)(?=[没不未]$HAN)""")
    private val arrowInsideWord = Regex("""(?<=$HAN)[↑↓↗↘](?=$HAN)""")
    private val numberedTitle = Regex("""^\s*[0-9０-９]{1,5}[：:](?=$HAN)""")
    private val interruptedTitleNumber = Regex(
        """^第[$DIGIT]{1,10}([^：:\r\n]{6,36}?)(?=[$DIGIT]{1,5}[章节卷回][：:])""",
    )
    private val physicalQuantity = Regex("""[一二两三四五六七八九十半0-9０-９]+[尺寸](?=高|长|宽|厚|深)""")
    private val rotatedDigit = Regex("""(?:^|(?<=[，,：:把将]))[0-9０-９](?=(?:倒|翻)过来(?:[，,。！？]|$))""")
    private val identifierDeclaration = Regex(
        """[0-9０-９]{3,18}(?=(?:是|为|作为)(?:登记号|登记编号|档案号|订单号|设备编号|编号|账号|帐号)(?:[，,。！？；]|$))""",
    )
    private val repeatedSound = Regex("""([咳哈呵嘿哼呜嗯嗷哇嘶喔啧])\1{2,}""")
    private val dialogueParticle = Regex("""的(说)(?=[，,。！？…][”」』])""")
    private val deliberateQuotation = Regex(
        """(?:^|[。！？])(?:俗话说|老话说)[，,：:]?[“「『]?($HAN{4,24})(?=[”」』]?[，,](?:[哦噢嗯][，,])?这(?:句话|话|句)[^。！？]{0,24}说过[^。！？]{0,20}(?:再说|重复)(?:一遍|一次))""",
    )
    private val namedRecipient = Regex(
        """(?:喂给|递到|塞进|送到)($HAN{2,4}?)(?=[$ENCLOSED]?的?(?:嘴里|口中|嘴边|手里|手中|怀里))""",
    )
    private val euphemisticDeathComparison = Regex("""似[和与或][没沒未]似的?叠加态""")
    private val readableExpression = Regex(
        """以色娱人|不是吃醋的|姑凉|堂然(?=滚)|安心安意|人曹官|乐道(?=[:：]\s*[“「"])|""" +
            """不回去|(?:有了|取得|有所)成就就(?=\p{sc=Han})|够(?=过[一两][下次回把][\p{sc=Han}]{0,6}瘾)|""" +
            """少长云集|豁然开阔|让魔头疼|手眼交接(?=口耳相传)|口耳相传|熏衣(?=魔女)|(?:在|进|去|往|于)巴山|""" +
            """大兵(?=[\p{sc=Han}]{2,4}家(?:出发|走去|附近|里|[。！？]))|""" +
            """(?:就|还|可|却)不(?=好(?:了|吧|的)|行(?:了|吧|的)|愿意|合适|喜欢)|""" +
            """十八禁[？?][0-9０-９]{2,4}(?=的\p{sc=Han})|H(?=的人(?:竟|居然|也|都|就|不是))|""" +
            """未褪去|缩进坛子里|低头下[去来]|(?:修行|专门|用来|意在|擅长)阴人|[我你他她]那(?=的(?:记载|历史|传说))|""" +
            """侠客立|巨汝(?=大小姐)|吚吚(?=[呜嗚唔]{2})|(?<=知)该(?=如何)|所以说|孤垂(?=海外)|""" +
            """(?:这[么麼]|那[么麼]|如此)[大小深浅高低宽窄长短厚薄](?=的\p{sc=Han})|吵吵(?=闹)|有(?=感觉到)|""" +
            """此(?=次都)|(?<=手)别(?=在(?:身|背)?后面)|依然如此|随随便便|收起来(?=纸笔|照片|信件|行李)|""" +
            """在(?=[抵压架顶悬挂搭搁置][在于][^，。！？；]{2,16}的[^，。！？；]{1,12}下[，,])""",
    )
    private val emoticonFaces = Regex("""(?:[＊*]?[´｀`][^()（）\p{L}\p{N}\s。！？]{1,4}[)）]){2,}""")
    private val heardSpeaker = Regex("""听[见到](?:耳边)?($HAN{2,4}?)(?=的(?:柔|轻|低|高|大)?声(?:安慰|提醒|解释|询问|问候|回应))""")
    private val projectedLight = Regex("""(?:月光|阳光|日光|光线)$HAN{0,5}?([撒洒])(?=下|落|向|在|满)""")
    private val repeatedQuantity = Regex("""^一([个只条头位枚根张把])又一\1""")
    private val conditionalAdvice = Regex("""^若是?(?:无|没有)$HAN{1,8}可(?:去|住|投宿|落脚)[，,](?:[今明后][日天早晚]|可以|不妨|可|就)""")
    private val withChildren = Regex("""^孩子们?(?:相处)?(?:需要|应当|得|要)[^。！？]{2,32}(?:回答|敷衍)[^。！？]{0,18}孩子们?的问题""")
    private val possessiveAfterGesture = Regex(
        """(?:^|[”」』，,。])$HAN{2,4}?(?:戳了戳|拉了拉|碰了碰|推了推|扶住|看向)([他她])(?=的(?:老师|师父|师傅|师姐|师弟|同伴))""",
    )
    private val introducedSpeech = Regex("""(?:说道|问道|答道|喝道|(?:问|说|答|喊)(?:了|过)?[一两几](?:句话|句|声|番))$""")
    private val verseLine = Regex("""^($HAN{5,7})[，,]($HAN{5,7})[。.]?$""")
    private val soundCaption = Regex("""^[咚哐砰啪咔吱嘭嘶嗒叮啷当嚓]{1,4}[！!。]——[^，,。！？]{2,16}(声)(?=[。！？]|$)""")
    private val namedExpression = Regex("""[这那](名)(?=叫[^，,。！？]{2,14}的)""")
    private val previousTitle = Regex("""(?:^|[，,。！？“「])(前)(?=$HAN{1,3}(?:之魔女|掌门|宗主|会长|首席|队长|国王))""")
    private val completedQuoteColon = Regex("""(?<=[。！？!?][”」』])[：:]$""")
    private val reactionAfterQuote = Regex("""^(?:(?:身旁|一旁|旁边)[，,])?$HAN{2,5}(?:听到|闻言|见状)""")
    private val markedQuoteEnding = Regex("""(?<=[”」』])[㈠-㈨⑴-⑼]$""")
    private val markedVerseLead = Regex("""——(?:[$ENCLOSED$DIGIT])$""")
    private val sightBeforeVerse = Regex("""(?:只见|便见|却见)[他她它]$""")
    private val plainDigitBeforeDialogue = Regex("""^[ 　\t]*([一二三四五六七八九])(?=[“「『])""")
    private val digitBeforeObservation = Regex("""^([$ENCLOSED])(?=(?:看到|看见|忽见|听到|只见)[这那])""")
    private val digitBeforeSceneTransition = Regex("""^($HAN)(?=(?:与此同时|同一时间|而此时)[，,])""")
    private val inlineHeadingGroup = Regex("""^第[$DIGIT]+章[：:]$HAN{2,12}(〄[麇峮羣囷])""")
    private val teachingTitleCode = Regex("""^第[$DIGIT]+章[：:]教学相([^\r\n，,。！？]{8,28}灵盟)长$""")
    private val questionTailGroupCode = Regex(
        """[！？!?]([^\r\n，,。！？“”「」]{10,38}?)(?i:qun)(?=[”」』]$)""",
    )
    private val codedSpeakerTitle = Regex("""^([$HAN])(?=(?:齐天大圣|观音菩萨|玉皇大帝|太上老君)[：:]\s*[“「『])""")
    private val titleInDialogueAction = Regex(
        """[”」』]([主王帝佛僧])(?=(?:指着|指向|抬手|挥手|看向|望向|笑道|问道|低头|点头|摇头|转头)[^。！？“”「」]{0,18}[，,：:]\s*[“「『])""",
    )
    private val affectionateNameAfterCount = Regex("""两个(?:好)?孩子[：:]\s*(小)(?=$HAN{2,4}[和与、]$HAN{2,5})""")
    private val codedArrowTail = Regex("""(?<=[。！？.!?][0-9０-９])[↑↓↗↘]$""")
    private val narrativeCodePrefix = Regex("""^(?:想到(?:这里|此处)|说到这里|见此|见状|回过神来)[，,]""")
    private val storySpell = Regex("""(?:只是|就是|方才用的|施展)([$HAN]{2,6}术)(?=的(?:基本|初步)运用)""")
    private val namedCreature = Regex("""^[$ENCLOSED$DIGIT]?([鹰狐豹狮鹿熊狼蛇龙]$HAN)(?=第[一二三四五六七八九]个(?:冒头|出声|开口|举手))""")
    private val incorrectSpokenName = Regex("""[，,](\p{sc=Han}{2,5}?)(?:小姐|先生|阁下)(?=[！!?？][”」』])""")
    private val explicitNameCorrection = Regex("""^(?:——|[“「『])我(?:的名字是|叫)(\p{sc=Han}{2,5}?)[啊呀][！!。]""")
    private val interruptedPlaceClause = Regex("""[楼厅馆店屋院室][里内中]([$HAN])(?=[，,]乌烟瘴气)""")
    private val interruptedWatchTime = Regex("""[一二三四五]更时([一二三四五六七八九])(?=分[，,。！？])""")
    private val markedTimePassage = Regex("""^([一二三四五六七八九零〇])(?=时光流转[，,](?:悠悠|倏忽|转眼|转瞬))""")
    private val interruptedStateClause = Regex("""(?:乌烟瘴气|寂静|死寂|漆黑|狼藉)一片([$HAN])(?=[，,。！？])""")
    private val interruptedSpeechClause = Regex("""(?:[笑问答喊怒吼]|(?:低|轻|高|大)声)([$HAN])(?=道[：:]\s*[“「『"])""")
    private val interruptedHonorific = Regex("""太上老([$HAN])(?=君(?:轻抿|抿|举杯|拿起|笑|望|看|接过))""")
    private val interruptedTea = Regex("""(?:抿|喝|啜)一口茶([$HAN])(?=水[，,][$HAN]接着才)""")
    private val interruptedAfterTea = Regex("""(?:抿|喝|啜)一口茶[$HAN]水[，,]([$HAN])(?=接着才)""")
    private val interruptedToday = Regex("""(?:莫不是|难道是)[$HAN]{1,5}今([$HAN])(?=日(?:干|做)太多活)""")
    private val interruptedRequestClause = Regex("""[让令叫]([$HAN])(?=[这那][$HAN]{2,6}(?:自己|亲自|亲手))""")
    private val interruptedReduplication = listOf(
        "偷偷" to "摸摸", "干干" to "净净", "慌慌" to "张张", "跌跌" to "撞撞",
    ).map { (left, right) -> Regex("""$left([$HAN])(?=$right)""") }
    private val indefiniteCount = Regex("""(?:不少|许多|好些|很多)$""")
    private val markedDialogueTail = Regex("""[|｜}{｛｝]{2,4}$""")
    private val voicedAttribution = Regex("""(?:[叹笑怒喊斥]道|(?:低声|轻声|高声|开口)道)$""")
    private val pairedNameBrackets = Regex("""《[^《》\r\n]{1,40}》""")
    private val plainTitleWithNumber = Regex("""《[\p{sc=Han}A-Za-z][\p{sc=Han}A-Za-z0-9０-９]{1,39}》""")
    private val codedName = Regex("""[A-ZＡ-Ｚ][\p{sc=Han}]{1,3}(?:县|市|区|镇|村|山|岭|洞|岛|城|国|队)""")
    private val letterRole = Regex("""[A-ZＡ-Ｚ](小姐|先生|女士|同学)""")
    private val quotedRepeat = Regex("""(?<=[”」])[xX×][0-9０-９]{1,2}$""")
    private val ornamentedWord = Regex("""(?<=$HAN)([♂♀])$HAN\1(?=$HAN)""")
    private val authorGroup = Regex("""^(?:QQ群|群号|[QqＱｑ][QqＱｑ]群号)\s*[:：]\s*\d{5,12}$""")
    private val authorNotice = Regex("""月票|抽奖|中奖|进群领取|领奖|活动名单""")
    private val particleWordBoundary = Regex("""了了(?=不起|解|却|结|然|悟|当|断|事)""")
    private val repeatedInvocation = Regex("""叫(?:天天不应|地地不灵)""")
    private val referenceName = Regex("""[这那]($HAN{2,4}?)(?=如今|现在|近来|再说|的(?:修行|下落|踪迹|生死))""")
    private val nameAtDialogueOpening = Regex("""[：:][“「『]($HAN{2,3})(?=[，,])""")
    private val shortInterjection = Regex("""^\p{sc=Han}[！!？?…]{2,}[”」]?$""")
    private val rhetoricalEnding = Regex("""(?:又怎会|怎么会|岂会)[^，。！？]{1,10}$""")
    private val kickDestination = Regex("""^$HAN{1,5}(?:脚边|脚下|身边|面前)""")
    private val distributionLabel = Regex("""^(?:每日更新.{0,40}(?:小说群|QQ群)(?:[（(][^）)]{1,30}[）)])?|资源来自于?网络(?:[，,。！].*)?)$""")
    private val spacedNumerals = Regex("""(?:[\p{sc=Han}０-９0-9][ \t　]+){5,}[\p{sc=Han}０-９0-9]""")
    private val yearLabel = Regex("""^[A-ZＡ-Ｚ][0-9０-９]*(?:年|月|日)(?=[，,：:]|$)""")
    private val protectWordPairs = setOf("背板", "相临", "合口", "犹疑")
    private val instantAction = Regex("""(?:眼前|眼底|心头|脑中|面色)[一]?$""")
    private val finishedPerception = Regex("""^(?:瞥见|看见|听见|发觉|察觉|发现)了""")
    private val suddenAction = "暗亮黑白热惊怔愣"
    private val repeatedParticle = Regex(
        """([就才则便])\1(?!\1)(?=$HAN)|(?<![目标靶鹄])的的(?![的确])(?=$HAN)|""" +
            """(?<![觉获取领舍值难博赢认记])得得(?![得体当宜法罪意势手力益分宠])(?=$HAN)|""" +
            """(?<![领陆驻基天地荒草雪场落田山沟阵空本实耕])地地(?![地道表质界域])(?=$HAN)|""" +
            """(?<![不算明完忘罢])了了(?![了然分明])(?=$HAN)|(?<=[就倒])是是(?!是)(?=$HAN)|""" +
            """(?<=[站坐躺停留放摆挂夹困])在在(?=了)|(?<=[握拿攥端抱抓捧夹举]着)着(?=小小的|[这那]|一[只把个块])""",
    )
    private val enclosed = Regex("""[$ENCLOSED]""")
    private val markedNumeral = Regex("""[$ENCLOSED\d０-９]""")
    private val watermarkNumeral = Regex("""[$ENCLOSED$DIGIT]""")
    private val trailingWatermark = Regex("""(?<=[。！？？”」!?.])(?:[$ENCLOSED$DIGIT]|$PINYIN_NUMBER)$""")
    private val looseLatin = Regex("""(?<=$HAN)(?:[A-Za-z]|san|jiu|wu)(?=$HAN)""", RegexOption.IGNORE_CASE)
    private val strayPrefix = Regex("""^(?:[$ENCLOSED]|[0-9０-９A-Za-zＡ-Ｚａ-ｚ〇壹贰叁肆伍陆柒捌玖])(?=$HAN|[“「…—])""")
    private val romanFragment = Regex("""(?<=$HAN)[IVX]{2,5}(?=$HAN)""")
    private val pinyinNumber = Regex(PINYIN_NUMBER)
    private val encodedNumberTail = Regex("""(?:$PINYIN_NUMBER|[$DIGIT$ENCLOSED])[^\p{sc=Han}\p{sc=Latin}\d\s]{1,4}""")
    private val embeddedPinyin = Regex("""(?<=$HAN)$PINYIN_NUMBER(?=$HAN)""")
    private val conventionalCode = Regex("""[A-Za-zＡ-Ｚａ-ｚ][型号级组班区座款队]""")
    private val nonWhite = Regex("""[^\s\p{Z}]+""")
    private val shortHan = Regex("""$HAN{1,2}""")
    private val proseRun = Regex("""$HAN{8,}""")
    private val han = Regex(HAN)
    private val surnames = "王李张刘陈杨赵黄周吴徐孙马朱胡林郭何高罗郑梁宋谢唐许韩邓曹彭曾肖田董袁潘于蒋夏"
    private val readableModifiers = setOf("确实", "的确", "果然", "虽然", "然而", "似乎", "可能", "当然", "仍然", "已经")
    private val intentionalWording = Regex(
        """几大家(?=(?:吱吱呀呀|叽叽喳喳|吵吵闹闹)(?:地)?(?:在|各自))|歰(?:中恶鬼|欲(?=恶魔))|""" +
            """鲨(?=了(?:人|[一两几][个名]人))|牛奶猫|私密马赛""",
    )
    private val predicativeSimilarity = Regex(
        """(?:苦味|香气|香味|味道|口感|颜色|色泽|手感)(?:和|与|跟)[^，,。！？]{1,12}(仿佛)(?=[，,。！？；”」]|$)""",
    )
    private val normalPunctuation = "，。！？、；：“”「」《》…,.!?;:()（）"
    private val sentenceEnd = "。！？”」.!?\"…～—"
    private val titleLine = Regex("""^\s*(?:第[$DIGIT]+[章节卷回话]|序章|楔子|尾声|后记|番外|上架感言)(?:[ 　:：.．、]|$)""")
    private val chapterCaptionPrefix = Regex("""^\s*第[$DIGIT]{1,10}[章节卷回话][：:][ \t　]*""")
    private val captionGroupLabel = Regex("""[群羣峮囷裙][聊撩]""")
    private val captionGroupDigit = Regex("""(?i:$PINYIN_NUMBER)|[$ENCLOSED\d０-９]|$HAN""")
    private val forceAsDirectObject = Regex("""(?:控制不住|没控制住|收不住|没收住|使不出|用不出)力$""")
    private val groupLinkEnding = Regex("""[qQｑＱ][uUｕＵ][nNｎＮ]$""")
    private val comparative = Regex("""比[^，。！？；、,.!?;：:\n]{1,18}更$""")
    private val standaloneNumber = Regex("""^[（(\[]?[$DIGIT$ENCLOSED]+[）)\].．、：:]?(?:[ \t　]+|$)""")
    private val locative = Regex("""^(?:面前|身前|背后|身后|旁边|地上|路上|空中|眼前|半空)""")
    private val quotePairs = listOf('“' to '”', '「' to '」', '『' to '』', '〖' to '〗', '【' to '】')
    private val ellipsisLine = Regex("""…{2,}|\.{3,}""")
    private val hanNumerals = "零〇一二两三四五六七八九十百千万亿"
    private val interjections = "啊呀哦唉哎诶噢呃嗯呵哈喂欸咦好行是吁嘘啧哼吖呐哟"
    private val numericNoiseGlyphs = "零〇壹贰貳叁參肆伍陆陸柒捌玖"
    private val ordinaryProseRun = Regex("""(?:(?![$numericNoiseGlyphs])$HAN){8,}""")
    private val clauseAfterComma = Regex("""[，,]$HAN{6,}""")
    private val codedPromotion = Regex("""刺[猬蝟]$HAN{0,2}代[购購]""")
    private val sequentialPromotion = Regex("""刺[猬蝟].{0,2}代[购購][：:]?""")
    private val fullWidthLetter = Regex("""[a-zA-Zａ-ｚＡ-Ｚ]""")
    private val maskedPromotion = Regex("""(?:[搜蒐][索嗦]|[收搜蒐][锁鎖]).{0,4}[群峮羣]|[找搜蒐][书書][群羣峮]|中[转轉][群羣]""")
    private val countedNoun = Regex("""[$DIGIT]+[个枚颗只件本张位份座瓶块]($HAN{1,2})$""")
    private val moreAdjective = Regex("""^(?:灵活|自如|方便|可靠|稳妥|轻松|厉害)(?:[，。！？、,.!?；”」]|$)""")
    private val contactPerson = Regex("""^(?:远程(?:连线|通话)的(?:人|对方)|对方(?:[，。]|$))""")
    private val reflexiveIntrusion = Regex("""(?<=[我你他她它])另(?=自己)""")
    private val bracketedNumeral = Regex("""[（(][$DIGIT]+[）)]""")
    private val cohesiveWords = setOf("如果", "其实", "各自", "一样", "不是", "只是", "担心", "小心", "开心", "已经", "可是", "好看")
    private val optionalInsertions = "上下里内外前后边旁中给的地得了着过来去再就也起"
    private val nominalizedPlace = Regex("""整(?:个|家|栋|座)\p{sc=Han}{1,5}$""")
    private val habitBeforeOutfit = Regex("""(?:全年|常年|平时|平日|四季|一年到头)(?:就|只)$""")
    private val outfitAtClauseEnd = Regex("""^(?:长袍|法袍|校服|制服|便服|运动服|工装|西装)(?:[，,。！？；”」]|$)""")
    private val completedActionTime = Regex("""(?:这次|这回|刚才|方才|之前|先前|已经|早已)[^，,。！？；“”]{1,22}$""")
    private val proposedActionTime = Regex("""(?:回头|待会儿?|改天|下次|以后|要不|不妨)[^，,。！？；“”]{1,22}$""")
    private val jointFriendship = Regex("""^\p{sc=Han}{2,8}?一起\p{sc=Han}{1,8}?的(?:朋友|同伴|同学|校友)(?:[，,。！？；]|$)""")
    private val drinkingTea = Regex("""(?:茶杯|茶盏|茶碗|茶汤|茶水)[^，,。！？；“”]{0,12}$""")
    private val comparedSchool = Regex("""(?:比|论)[^，,。！？]{1,12}的话[，,](?:当时|当年|以前|如今)的\p{sc=Han}{2,6}$""")
    private val schoolComparisonOutcome = Regex("""^(?:不会输|不见得会输|不输|不吃亏|不落下风)""")
    private val ageLowerBound = Regex("""(?:[0-9０-９]{1,9}|[一二两三四五六七八九十百千万]{1,8})岁[+＋](?:[，,。！？；…”」]|$)""")
    private val depictionOfExpression = Regex("""^(?:\p{sc=Han}{0,9}的)?(?:模样|样子)""")
    private val explicitTimePreposition = Regex("""(?:而|但|偏偏)(在)(?=[这那]个[$DIGIT$ENCLOSED]?(?:时候|时刻|节点))""")
    private val intactSpokenQuestion = Regex("""开[$DIGIT$ENCLOSED]?口(问)(?=道[:：][“「『])""")
    private val establishedHorsePhrase = Regex("泯耳攒蹄")
    private val joinedMonkeyReference = Regex("泼猴猴性(?=顽劣|难驯|凶顽)")
    private val condition = Regex("""(?:如果|若是|倘若|假若)[^。！？；]{2,22}[，,]\s*那$""")
    private val conditionalResult = Regex("""^是(?:轻而易举|理所当然|小事一桩)(?:[，。！？；,.!?」”]|$)""")
    private val clippedTransition = Regex("""^(?:见此|说罢|这时|回过神来)[，,]""")
    private val framedWatermark = Regex("""^([—─━=～]{2,}\s*(?:《[^》\n]+》)?)(.+?)(\s*[—─━=～]{2,})$""")
    private val dividerPayload = Regex("""^[—─━]+\s*(\S.{10,94}?\S)\s*[—─━]+$""")
    private val sceneTime = Regex("""^\s*(?:是日|次日|当日|翌日|某日|当天|是夜|当晚)(?:午时|正午|清晨|早晨|黄昏|傍晚|深夜)?$""")
    private val quotedEllipsisWatermark = Regex("""^([“「]…{2,})(.+)([”」])$""")
    private val clothing = Regex("""衣服|衣裳|衣衫|服装|行头""")
    private val speechAttribution = Regex(
        """(?:冷声|低声|轻声|厉声|柔声|高声|小声|开口|应声|齐声|笑)到(?=\s*[：:]\s*[“「"])""",
    )
    private val spokenSequence = Regex("""^说吧[，,][^。！？]{1,16}(?:说|问|答|拜|喝|笑)道[：:]\s*[“「"]""")
    private val strayPinyinTail = Regex("""$PINYIN_NUMBER[#＃\\|_]{1,4}""")
    private val grammaticalPronoun = Regex("""(?:知道|觉得|以为|相信|好像|看见|听见|发现|担心|确定|告诉|让)$""")
    private val followingAuxiliary = Regex("""^(?:该|得|得要|要|想|会|能|可以|正(?:在)?|就)""")
    private val mistakenModalParticle = Regex("""[我你他她它](?:还|也|就|总|可|都)(的)(?=(?:先|再|挂个|找个|买个|等一|去一|把这|把那))""")
    private val narrativeTransition = Regex("""^(?:起身|随后|立即|接着|连忙|哪怕|若是|否则|是以|却|便|又)""")
    private val literalTail = Regex("""(?<=[。！？…”」!?.：:])(?:[$ENCLOSED$HAN\d０-９]|[a-zA-Z]{1,4})$""")
    private val fixedTypoWords = mapOf(
        "遭" to "糟", "附" to "服", "系" to "些", "有" to "要", "练习" to "联系", "边" to "便",
        "到" to "道", "吧" to "罢",
    )
    private val typoNeighborhoods = Regex(
        """遭(?=[，。！？,.!?]|$)|附(?=用)|(?<=某)系(?=地方)|(?<=还)有|练习(?=远程|对方)|""" +
            """(?<=那)边(?=是)|到(?=\s*[：:]\s*[“「"])|(?<=^说)吧(?=[，,])""",
    )
    private val duplicatedAction = Regex("""(?:放出|发出)(?=传出一声)""")
    private val promotionLead = Regex("""(?:中[转轉]|小说|小說|[找搜][书書])[qｑ][uｕＵ][nｎＮ][：:]""", RegexOption.IGNORE_CASE)
    private val questionEnding = Regex("""[吗嗎么麼呢吧否][？?][”」]?$""")
    private val entityContinuation = Regex("""^(?:却是|便是|闻言|见状|听到|这才|说道|问道|笑道)""")
    private val latinFragment = Regex("""[A-Za-z]+""")
    private val noiseFigures = Regex("""[$ENCLOSED${DIGIT}气]|$PINYIN_NUMBER""")
    private val codedGroup = Regex("""(?:[qｑ][uＵｕ][nＮｎ]|[群峮羣囷][.．…、]*聊|(?:提取|月费)[群峮羣])""", RegexOption.IGNORE_CASE)
    private val interruptedLatinGroupSuffix = Regex("""[qｑ][uｕ][『「〔][nｎ]$""", RegexOption.IGNORE_CASE)
    private val disguisedGroupChat = Regex("""[群峮羣囷裙帬裠][.．…、]*[聊撩]""")
    private val markedGroupBeforeContrast = Regex(
        """^[ \t　]*([群羣]([^，,。！？]{3,16}?)[A-Z]{2,6}&[A-Z]{2,6}([^，,。！？]{2,12}?))""" +
            """(?=[ \t　]*(?:但是|不过|然而|只是)\p{sc=Han})""",
    )
    private val groupInsideRate = Regex(
        """([查命匹出通正重])([〜～~（($ENCLOSED][^，,。！？；“”]{6,25}?[帬裠羣峮囷裙])([重中配勤过确复]率)""" +
            """(?=[百伯]分之[百伯](?:[，,。！？；”」]|$))""",
    )
    private val rateWords = setOf("查重率", "命中率", "匹配率", "出勤率", "通过率", "正确率", "重复率")
    private val groupBeforeAppearance = Regex(
        """(?<=[的着])([帬裠羣峮囷裙][^，,。！？；“”]{7,23}?)(?=(?:雪白|洁白|白皙|光滑|细腻|苍白)(?:肌肤|皮肤|手腕|脸颊))""",
    )
    private val groupInsideToday = Regex(
        """(?:记录|记下|回到|度过|忘掉)今([^，,。！？；“”]{8,36}?[帬裠羣峮囷裙])(?=天[，,。！？])""",
    )
    private val markedChatPrefix = Regex("""[〝〞〟][群峮羣囷裙帬裠][聊撩](?=[〡-〩〸〹〺])""")
    private val markedChatSuffix = Regex("""[&＆][峮羣囷裙帬裠][聊撩](?=[—─━”」』]|$)""")
    private val damagedChatSuffix = Regex("""[群峮羣囷裙帬裠][聊撩](?=$HAN)""")
    private val plainGroupChatTail = Regex("""(?<=[。！？”」])($HAN{8,13})[群峮羣囷裙帬裠][聊撩]$""")
    private val groupCodeBeforeParticle = Regex("""[逡群峮羣囷裙帬裠][^。？！…“”「」\r\n]{9,42}?(?=[嘛呢吧哩][…～。！？]{1,6}[”」]?$)""")
    private val dialogueTransition = Regex("""^[“「]起(?:可是|但是|不过|然而)""")
    private val playfulCompliment = Regex("""[“「]好赤[！!?。…]""")
    private val peopleStanding = Regex("""(?:分队|排队|列队|各自|纷纷|连忙|众人)[^，。！？]{0,8}站(?:好|定|住|队)""")
    private val splitNumericPinyin = Regex("""(?<![A-Za-z])[A-Za-z]+(?:[\s　]+[A-Za-z]+)+""")
    private val normalPlaceAfterMarker = Regex("""^(?:地上|面前|眼前|身边|身后|怀里|身上)(?:[磕坐跪躺趴倒放滚落停休等写说喝站等睡挥行。，、！？]|$)""")
    private val strongPairs = cohesiveWords + setOf("之后", "早已", "大喜", "大恩", "面色", "一瞬", "的话", "话音",
        "本事", "异彩", "微微", "近来", "后悔", "了解", "留意", "顿时", "苦求", "求道", "还是", "开口", "方向", "悟空")
    private val repeatedCodedPronoun = Regex("""[我你他她它咱]们$""")
    private val groupChatEnd = Regex("""^[.．…、]{1,4}聊""")
    private val codedChatMarker = Regex("""[群峮羣][.．…、]{1,4}聊""")
    private val soundLikeNumber = "壹贰叁肆伍陆柒捌玖貳參陸〇零气"
    private val orphanPlus = Regex("""(?<=$HAN)\+$""")
    private val bareTime = Regex("""(?:日子|时日|时光|时候|日常|时辰)$""")
    private val lightBeforeFigure = Regex("""(?:黄昏|暮色|夜色|黎明|月光|余晖|日光|灯光)之$""")
    private val pinyinFooter = Regex("""(?<=[。！？…])$PINYIN_NUMBER[^\p{sc=Han}\p{sc=Latin}\d\s—─━]{2,16}$""")
    private val markedDigitWithBacktick = Regex("""(?<=[。！？])[0-9０-９][\x60｀]$""")
    private val numberedQuoteFooter = Regex("""(?<=[”」])([0-9０-９][^\p{sc=Han}\p{sc=Latin}\s—─━“”「。！？]{8,28})$""")
    private val quotedGroupBeforeInterjection = Regex("""^[“「]([^。！？“”「」\r\n]{7,27}?[qｑ][uｕ][nｎ])(?=[啊哦呀咦嗯欸][？?！!])""", RegexOption.IGNORE_CASE)
    private val codeInSilentDialogue = Regex("""^[“「『]([^。！？…“”「」『』\r\n]{8,26}[群帬裠峮羣])(?=…{1,3}[”」』]$)""")
    private val groupBeforeAdditionalClause = Regex(
        """(?:同时|另外|此外|而且)("[^"\s　。！？“”「」]{8,24}[群裙羣峮帬裠])(?=(?:还|也|同样)有)""",
    )
    private val codeInExceptionClause = Regex(
        """除([^\r\n，,。！“”「」]{8,40}?[群羣峮][^\p{L}\p{N}，,。！？…“”]{0,4}[:：])""" +
            """(?=了[我你您他她它](?:们)?[，,](?:还有|还会|谁|再|就|也|其他|其余|没))""",
    )
    private val strandedArticles = Regex("""(?:那|这)[三四五六七八九]($HAN{2,4})""")
    private val numeralAfterVoice = Regex("""(?:仙友|恩公|前辈|先生|阁下)$""")
    private val observedNumeralNoise = Regex("""(?:拿出|掏出|取出|摸出)[三四五六七八九]""")
    private val interruptedGesture = Regex("""([摇点])了([二三四五六七八九])\1(?=头|脑袋)""")
    private val interruptedSpeechGesture = Regex(
        """(?:只是|这才|随后|随即|便)([二三四五六七八九])(?:拱手|抱拳|点头|颔首|躬身)([二三四五六七八九])(?=(?:赞|笑|谢|答|说|问)?道[：:])""",
    )
    private val interruptedPosition = Regex("""(?:静坐|端坐|站立|躺卧)([二三四五六七八九])(?=在$HAN)|听到([二三四五六七八九])(?=这里[，。])""")
    private val bareInstrument = Regex("""^(?:戒尺|拂尘|酒壶|玉佩|毛笔|竹尺|木剑|烟杆)(?:笑道|说道|[，,。！？])""")
    private val countingWords = "件个人把柄枚张根片条只匹本卷层串套队家箱种位趟式门组面对副支艘盏台具套套"
    private val encodedPromotion = Regex(
        """(?:[qｑ][uＵｕ][nＮｎ]|嗖[^\p{sc=Han}]{0,5}嗦|[中仲肿腫收搜蒐][^\p{sc=Han}]{0,5}[转轉锁鎖索])[^\p{sc=Han}]{0,6}[:：]""",
        RegexOption.IGNORE_CASE,
    )
    private val codedPromotionOpening = Regex(
        """(?:[中仲肿腫](?:[ˇ〕〙〛]{0,3}[zｚ][hｈ][uｕ][aａ][nｎ])?[qｑ][uｕ][nｎ]|""" +
            """刺[^\p{sc=Han}\r\n]{0,2}[猬蝟][^\p{sc=Han}\r\n]{0,8}[折摺]?[^\p{sc=Han}\r\n]{0,8}代[购購])[^\p{sc=Han}\r\n]{0,5}[:：]""",
        RegexOption.IGNORE_CASE,
    )
    private val groupCodeAtEnd = Regex("""(?<=[。！？”」])([^。！？“”「」\r\n]{8,48}[qｑ][uＵｕ][nＮｎ])$""", RegexOption.IGNORE_CASE)
    private val disguisedChatCode = Regex("""(?<=\s)([群峮羣]撩[^。！？“”「」\r\n]{8,30})(?=[。！？]|$)""")
    private val punctuatedRelease = Regex(
        """$HAN[^\p{sc=Han}\s“”「」]{1,5}$HAN[^\p{sc=Han}\s“”「」]{1,5}首[^\p{sc=Han}\s“”「」]{1,5}发""",
    )
    private val compactCodeWithPromotion = Regex(
        """([$ENCLOSED$DIGIT](?:[$ENCLOSED$DIGIT]|[^$ENCLOSED$DIGIT\p{sc=Han}\p{sc=Latin}\p{Z}\s。！？“”「」]){5,32}+)${codedPromotionOpening.pattern}""",
        RegexOption.IGNORE_CASE,
    )
    private val encodedGroupTail = Regex("""(?<=[”」])[a-zA-Z]{2,4}$""")
    private val afterSpokenColon = Regex("""[:：]$""")
    private val capitalFollowVerbs = Regex("""(?:开口|说道|发问|笑道|思索|指着|听到|看向|闻言|摇头|点头)""")
    private val referredPerson = Regex("""(?:被|让|请|见|喊|问)($HAN)(?=再?(?:开口|说话|说道|说|问|讲话|大笑|锁喉|骚扰|回答|起床|上学))""")
    private val reportAction = Regex("""^(?:表示|解释|开口|说道|问道|低声|叹气|皱眉|抱怨|提醒|点头)""")
    private val possessiveHand = Regex("""(?:她|他|人|公主|孩子|姑娘|少年|客人)(?:$PINYIN_NUMBER)?的(?:气)?手$""")
    private val closingWatermark = Regex("""[。！？…][$ENCLOSED${DIGIT}]+[”」]""")
    private val incompleteCount = Regex("""(?:善了|好了|说完|办妥|盖好|完了|清楚了)$""")
    private val finishedNegatedAction = Regex("""(?:不再|不会再)(?:吃人|伤人|害人|作恶|生事|惹祸|喝酒|赌钱)$""")
    private val loneNumberBeforeParticle = Regex("""^(?:只见|只是|只有|只能)(?:\p{sc=Han}|[，,])""")
    private val pluralPronoun = Regex("""^(?:我等|你等|尔等|汝等|咱们|他们|她们)(?:这|都|会|可|就|也|却|在|已|再|一|同|上|下|自|本|[，,])""")
    private val interruptedDirection = Regex("""(?:去|回|走|跑|进|出|来|到|上|下|过|爬|逃|飞)不[$DIGIT](?=了(?:[，,。！？”]|$))""")
    private val interruptedBed = Regex("""(?:躺进|钻进|钻入|缩进|拱进|扑进)[$DIGIT](?=被窝(?:里|中|[，,。！？]|$))""")
    private val denseWordBridge = listOf("但是", "可是", "不过", "然后", "这时候", "糖葫芦", "弼马温",
        "龙王", "观音", "荡尽", "还俗", "想了想", "打了个", "看着", "不容易", "愣了一瞬", "拱手赞").flatMap { phrase ->
        (1 until phrase.length).map { i -> phrase.take(i) to phrase.drop(i) }
    }
    private val numberedPlace = Regex("""^[一二三四五六七八九][\p{sc=Han}]{1,3}(?:洞|楼|山|府|城|寺|镇|殿)""")
    private val groupBeforeDemonstrative = Regex("""(?:听到|听见|听完|闻听)([群峮羣])(?=(?:这|那)(?:番?话|段话|个消息|么一说))""")
    private val fixedWordBridges = cohesiveWords + setOf(
        "或许", "时候", "辅导", "连忙", "了解", "连接", "振动", "知道", "上次", "下次", "满脸", "都有", "房间", "沉眠", "意思",
        "理所当然", "情不自禁", "毫不犹豫", "恍然大悟", "一如既往", "不由自主", "一模一样", "一起", "中奖", "嫌弃", "听不懂", "没有",
        "现在", "事情", "的哨声", "倒是", "节骨眼上", "在平躺", "这样", "人家", "提议", "留意", "重要", "不行",
    )
    private val promotionSplitWords = fixedWordBridges +
        setOf("喜欢", "不可一世", "夹心酱", "出现", "现身", "地方", "这边的", "那边的", "这里的", "那里的", "附近的", "好好说话", "废物", "只觉得")
    private val doorwayBeforeWatermark = Regex("""(?:大门|后门|房门|洞门|院门|城门|宫门|山门|营门|校门|寨门|庙门|殿门)$""")
    private val interruptedZeroClauses = listOf(
        Regex("""一大家子(〇)(?=不容易|不简单|很不容易)"""),
        Regex("""[你他她][这那](〇)(?=\p{sc=Han}{1,4}(?:可别|别再|千万别))"""),
    )
    private val strayLetterBeforeRepeatedCount = Regex("""[，,](l)(?=一个又一个\p{sc=Han})""")
    private val lexicalBridgePatterns = fixedWordBridges.flatMap { word ->
        (1 until word.length).map { split ->
            Regex("""(?<=${word.take(split)})(?=([^\r\n]{6,36}?)(?=${word.drop(split)}))""")
        }
    } +
        listOf(
            Regex("""(?<=(?:变小|变大|缩小|变高|变矮))([^\r\n]{6,36}?)(?=了)"""),
            Regex("""(?<=(?:感觉|觉得|显得))([^\r\n]{6,36}?)(?=(?:更加|格外|尤其))"""),
            Regex("""(?<=(?:这么|那么))([^\s，,。！？“”]{8,28}?)(?=(?:正式|客气|认真|郑重|着急|心急|麻烦|为难))"""),
        )
    private val trailingGroupName = Regex("""(?<=[了过着])([\p{sc=Han}\p{sc=Latin}\d]{7,24}[群帬裠峮羣])(?=[。！？“”])""")
    private val inlineTaggedGroup = Regex(
        """(?<=[我你您他她它]的)([^\s\r\n，,。！？“”「」]{8,36}?[qｑ][uｕ][nｎ])(?=$HAN)""",
        RegexOption.IGNORE_CASE,
    )
    private val pinyinGroupBeforeLocation = Regex(
        """(?<=是)([qｑ][uｕ][nｎ]([^\s\r\n，,。！？“”「」]{8,30}?))""" +
            """(?=(?:在|从)\p{sc=Han}{1,12}?(?:买|购|取|领|捡|拿|带|订)\p{sc=Han}{0,6}(?:[，,。！？“”」]|$))""",
        RegexOption.IGNORE_CASE,
    )
    private val romanDigits = Regex("""[IVX]{2,6}""")
    private val romanGroupToken = Regex("""[IVX]+""")
    private val romanGroupDigits = setOf("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX")
    private val numericGroupLabel = Regex("""[帬裠峮羣囷麇逡裙](?:[聊撩])?""")
    private val groupBeforeChapterNumber = Regex(
        """^第(${numericGroupLabel.pattern}([\p{sc=Han}0-9０-９]{8,12}?))(?=[$DIGIT]{1,10}[章节卷回][：:])""",
    )
    private val wholeCodedName = Regex("""(?:[玲灵靈泠凌磷领零][梦夢]|[群帬裠裙囷峮羣]$)""")
    private const val distributorNamePrefix = """[玲灵靈泠凌磷领零]["＂$＄·._!！\[（('#＃\\-]{0,2}"""
    private val distributorStamp = Regex("""${distributorNamePrefix}[梦夢]""")
    private val disguisedDistributorStamp = Regex(
        """${distributorStamp.pattern}|[玲灵靈泠凌磷领零][〰〷〻·._ 　]{0,2}[梦夢猛]""",
    )
    private val distributorCodeStamp = Regex(
        """${distributorStamp.pattern}|(?:[玲灵靈泠凌磷领零][ 　\t]{1,2}|(?i:ling)[ 　\t]{0,2})[梦夢]""",
    )
    private val leadingDistributorStamp = Regex(
        """^[ 　\t]*(${distributorCodeStamp.pattern}[^\r\n，,。！？“”]{8,30}?)(?=(?:不过|可是|但是|其实|原来|后来)[\p{sc=Han}，,])""",
    )
    private val leadingGroupNumber = Regex(
        """^[ 　\t]*([麇峮羣囷帬裠][^\s，,。！？“”]{8,12})[ 　\t]+(?=$HAN|[“「『])""",
    )
    private val signedNumberBeforeIndent = Regex(
        """^[ 　\t]*([^\s，,。！？“”]{8,24}${distributorStamp.pattern})(?=[ 　\t]+(?:$HAN|[“「『]))""",
    )
    private val distributorCodeBeforeIndent = Regex(
        """^[ 　\t]*((?:${distributorCodeStamp.pattern})([^\r\n　，,。！？“”]{8,25}${bracketedNumeral.pattern}))""" +
            """(?=　+(?:$HAN|[“「『]))""",
    )
    private val distributorNumberBeforeQuote = Regex(
        """^[ 　\t]*((?:${distributorCodeStamp.pattern})([^\s　，,。！？“”「」『』]{8,25}))(?=[ 　\t]+[“「『])""",
    )
    private val disguisedStampBeforeIndent = Regex(
        """^[ 　\t]*([A-Za-z]{0,2}[玲灵靈泠凌磷领零]盟)([^\s，,。！？“”]{8,28})(?=[ 　\t]+(?:不过|可是|但是|嗯|[“「『]))""",
    )
    private val parenthesizedGroupLink = Regex(
        """([（(][一二三四五六七八九0-9０-９][）)][^\r\n，,。！？“”]{7,28}?君羊)(?=$HAN)""",
    )
    private val groupLabelBeforeIndent = Regex("""^(君羊[^\r\n，,。！？“”]{8,25}?)(?=　+$HAN)""")
    private val referringToMoney = Regex("""^(?:这|那)(?:部分|些|笔)(?:钱|资金|预算)""")
    private val drawnHeart = Regex("""(?:画|勾|描)(?:了|出)?(?:一)?[个颗枚]爱心$""")
    private val leadingNumberBeforeGroupLabel = Regex(
        """^[ 　\t]*([^\s，,。！？“”「」]{8,24}[qｑ][uｕ][nｎ])(?=[ 　\t]+(?:$HAN|[“「『]))""",
        RegexOption.IGNORE_CASE,
    )
    private val markedCharacterName = Regex("""(?:恶魔|魔女|魔王|天使)[·・‧]($HAN{1,4}?)(?=的|[，,.。！？]|$)""")
    private val heldObjectBeforeCode = Regex("""(?:抓紧|握紧|握住|攥紧|拿起|举起|抓起|提起)$""")
    private val heldObjectAfterCode = Regex("""(?:魔杖|扫帚|宝剑|长剑|弓箭|匕首|武器|木剑|法杖)""")
    private val interruptedTimeClause = Regex(
        """(?<=(?:化缘|赶路|走路|念经|说话|吃饭|出门|施法|施术|打听|听讲|回来|回去|过桥|行礼|读书)的)([^\r\n]{8,35}?)(?=时候[\p{sc=Han}，,])""",
    )
    private val codeInsideKnownWord = listOf(
        Regex("""(?<=太)([^\r\n，,。！？“”]{8,34}[麇峮帬裠裙])(?=阳(?:从|打)西边(?:出来|升起))"""),
        Regex("""(?<=怎么)([羣峮群裠][^\r\n，,。！？“”]{8,32}?)(?=了[？?])"""),
        Regex("""(?<=(?:怠惰|迟缓|疲惫)状态)(${distributorStamp.pattern}[^\r\n，,。！？“”]{8,28}死)(?=加强了)"""),
        Regex("""(?<=在一)([裠帬峮群][^\r\n，,。！？“”]{8,28}?)(?=起[，,。！？])"""),
        Regex("""(?<=[我你他她])([^\r\n，,。！？“”]{8,32}?${distributorStamp.pattern})(?=的(?:小猫|小狗|伙伴))"""),
        Regex("""(?<=研)([裠帬峮群][^\r\n，,。！？“”]{8,28}?)(?=究(?:吧|一下|了|[，,。]))"""),
        Regex("""(?<=派)([^\r\n，,。！？；;“”]{8,32}?)(?=遣$HAN)"""),
        Regex("""^[“「『][这那]([^\r\n，,。！？；;“”]{8,32}?)(?=个[.…]{2,6})"""),
        Regex("""(?<=(?:这段|那段)时)([裙群峮羣][^\r\n，,。！？“”]{8,32}?)(?=间(?:的|里|以来))"""),
        Regex("""(?<=[个月天]没)([^\r\n，,。！？“”]{8,34}?${distributorStamp.pattern})(?=见(?:有什么|有没有|，|。))"""),
        Regex("""(?<=[年月天]前)([（(][一二三四五六七八九][）)][^\r\n，,。！？“”]{8,28}?[踆裙麇])(?=的事情)"""),
        Regex("""(?<=遇到走)([^\r\n，,。！？“”]{8,28}[群峮羣裠帬囷])(?=丢的)"""),
        Regex("""(?<=直到[上下][ 　\t])([群峮羣裠帬囷][^\r\n，,。！？“”]{8,34}?)(?=午$HAN{2,5}放学)"""),
        Regex("""(?<=[开张])([^\r\n。！？“”]{8,44}?)(?=口(?:问道|说道|答道|笑道|叫道|骂道|喝道))"""),
        Regex("""(?<=实验材)([箘峮羣][^\r\n，,。！？“”]{8,32}?)(?=料[、，,。！？“”])"""),
        Regex("""(?<=铭心)([」』]?君羊[^\r\n，,。！？“”]{8,30}?)(?=刻骨)"""),
        Regex("""(?<=亲)([裠帬峮羣][^\r\n，,。！？“”]{8,32}?)(?=密(?:姿势|接触|关系|相处))"""),
        Regex("""(?<=为什)([^\r\n，,。！？“”]{8,32}?)(?=么$HAN)"""),
        Regex("""(?<=[听看读弄]不)([^\r\n，,。！？“”]{8,32}?)(?=懂(?:啦|了|也|这|那|啊|吗|[，,。！？]))"""),
        Regex("""(?<=真)([^\r\n，,。！？“”]{8,26}?""" + distributorStamp.pattern + """)(?=的是)"""),
        Regex("""(?<=(?:脚步|步履)轻[盈快])([^\r\n，,。！？“”]{8,28}?)(?=地(?:往下|往上|朝前|走|跑))"""),
        Regex("""(?<=属)([^\r\n，,。！？“”]{8,32}?)(?=于(?:危楼|危房|险境|禁区|遗迹|古迹))"""),
        Regex("""[钱款价费][都也就]?快(〔[^\r\n，,。！？“”]{8,34}?${distributorStamp.pattern})(?=够(?:买|租|换|付))"""),
        Regex("""(?<=到)([^\r\n，,。！？“”]{8,35}?[qｑ][uｕ][nｎ])(?=现在为止[，,。！？])""", RegexOption.IGNORE_CASE),
    )
    private val groupCodeBeforeSpeechPause = Regex(
        """(?<=\p{sc=Han})([峮羣帬裠囷]${bracketedNumeral.pattern}[^\r\n，,。！？“”「」『』…]{7,32})(?=…{1,3}[”」』])""",
    )
    private val groupCodeBeforeQuietSpeech = Regex(
        """(?:小声|低声|轻声|轻轻)([^\r\n，,。？；“”「」『』]{8,34}?[逡踆帬裠峮羣囷])""" +
            """(?=(?:嘀咕|咕哝|嘟囔|呢喃|自语))""",
    )
    private val groupCodeBeforeVisitActivity = Regex(
        """(?<=(?:[我你他她]家|家里|住处))([qｑ][uｕ][nｎ]([\p{sc=Han}\dOoＯｏ]{8,12}?))""" +
            """(?=(?:补补?课|吃(?:顿|点)饭|喝(?:杯|点)茶|坐坐))""",
        RegexOption.IGNORE_CASE,
    )
    private val groupCodeAfterFinalParticle = Regex(
        """(?<=[啊呀呢吧啦嘛])(\p{sc=Han}[ \t　]+[A-Z][^\r\n，,。！？“”「『]{7,32}[箘逡峮羣帬裠])""" +
            """(?=[。！？][”」』]?$)""",
    )
    private val splitPinyinGroupTail = Regex(
        """(?<=[啊呀呢吧啦嘛])([IVX]{1,4}[^\r\n，,。！？“”「『]{7,28}[麇峮羣囷帬裠])""" +
            """(?=[。！？][”」』]?[ \t　]*$)""",
    )
    private val splitNumberSyllable = Regex("""(?<![a-z])[a-z]{1,3}[ \t　][a-z]{1,3}(?![a-z])""")
    private val colloquialDegree = Regex("""忒(?:麻烦|费劲|困难|难受|吓人|贵|累|难)""")
    private val codeInsideActorName = Regex(
        """^\s*\p{sc=Han}([^\r\n，,。！？“”]{8,36}?宭)\p{sc=Han}""" +
            """(?=(?:嘟起脸来|抿了抿嘴|撇了撇嘴|摇了摇头|点了点头|叹了口气))""",
    )
    private val groupInsideNegativeAbility = Regex(
        """(?:还|仍|也)([逡峮羣][^\r\n，,。！？；“”]{8,25}?)(?=没(?:法|办法)(?:问|说|出去|进去|回答)[，,。！？“”])""",
    )
    private val romanGroupBeforeNegation = Regex(
        """(?:还|仍|也)([帬裠峮羣囷][^\r\n，,。！？；“”]{8,35}?)(?=不(?:是|想|会|能|准|敢|愿))""",
    )
    private val numericGroupBeforeMealClause = Regex(
        """^[ \t　]*([帬裠峮羣囷麇逡裙][^\r\n，,。！？“”]{8,37}?)""" +
            """(?=(?:[饭菜]吃|[酒茶汤水]喝)(?:饱|完|够)了)""",
    )
    private val groupCodeBeforeWrittenNote = Regex(
        """^([箘峮羣]$HAN{1,3}(?i:ling|lin|yi|er|san|si|wu|liu|qi|ba|jiu)$HAN{6,18}?)(?=(纸条|字条|便签|信纸)上(?:写着|写了|记着))""",
    )
    private val searchCodeInsidePlace = Regex(
        """(?<=洞门|山门|庙门)([sｓ][oｏ][uｕ][sｓ][uｕ][oｏ][:：][^\r\n，,。！？“”]{8,30}?)(?=[内外前后][，,。！？])""",
        RegexOption.IGNORE_CASE,
    )
    private val searchCodeAfterUncertainty = Regex(
        """(?<=不解|困惑|疑惑|纳闷)([艘搜嗖][嗦索][^\p{sc=Han}\r\n，,。！？]{0,5}[:：][^\r\n，,。！？“”]{8,32}?)(?=[，,])""",
    )
    private val searchCodeInPoliteProhibition = Regex(
        """勿([蒐搜嗖][索嗦][:：][^\r\n。；“”「」]{9,40}?)(?=要(?:再)?(?:行礼|多礼|拜谢)[，,。！？])""",
    )
    private val transferLabelBeforeQuoteEnd = Regex(
        """[中仲肿腫][zｚ][hｈ][uｕ][aａ][nｎ][qｑ][uｕ][nｎ][:：](?=[。！？?!][”」』]$)""",
        RegexOption.IGNORE_CASE,
    )
    private val politeRequestAfterCode = Regex(
        """(?:仙友|道友|师父|师傅|老师|前辈|长老)(?=帮忙|帮我|相助|指点|照看|出手|代为)""",
    )
    private val distributorNumberStamp = Regex(
        """${distributorCodeStamp.pattern}|${disguisedDistributorStamp.pattern}|${distributorNamePrefix}(?:猛|[＊*][梦夢])""",
    )
    private val publisherCodeBeforeAskedPerson = Regex(
        """(?:找机会|试着|顺便|单独|专门)问((?:${distributorNumberStamp.pattern})[^\r\n，,。！？；“”]{8,33}?)""" +
            """(?=了\p{sc=Han}{2,6}关于)""",
    )
    private val splitDistributorGroup = Regex(
        """[玲灵靈泠凌磷领零][ 　]+[A-ZＡ-Ｚ][梦夢猛孟][ 　]+($HAN{3})(?i:lin[0-9０-９]?g)($HAN{5})""",
    )
    private val numericPayloadBeforeEnergy = Regex(
        """(?:注入|灌注|凝聚|输送)(($HAN{2})[ 　]{2,}[^\r\n，。！？“”]{8,30}?)(?=(?:魔力|灵力|法力|真气)[，。！？])""",
    )
    private val numericPayloadAfterInterjection = Regex("""^[嗯呃唔]([^\r\n，。！？“”]{8,28})(?=[，,])""")
    private val beforeQuoteStamp = Regex("""^([^\r\n“”「」『』]{6,30}?(?:${distributorCodeStamp.pattern}))(?=[\s　]*[“「『])""")
    private val insideQuoteStamp = Regex("""^[“「『]([^\r\n“”「」『』]{6,30}?(?:${distributorCodeStamp.pattern}))(?=$HAN)""")
    private val countdownOpening = Regex("""^三、[ \t　]*""")
    private val countdownContinuation = Regex("""二、[ \t　]*一(?=[，,。！？!?…”」』]|$)""")
    private val releaseStamp = Regex("""^([\s，,|/^%％\\\[(（!！.}-]{0,4})首([, 　!！.·_^|/+＋$＄{#＃%％-]{0,4})[发發]""")
    private val obfuscatedQuoteTailRelease = Regex(
        """(?<=[啊呀呢啦吧嘛])[玲灵靈泠凌磷领零][*,，·_^|/+%~&＃#-]{1,4}[梦夢]""" +
            """[*,，·_^|/+%~&＃#-]{1,4}首[*,，·_^|/+%~&＃#-]{1,4}[发發](?=[。！？][”」』]$)""",
    )
    private val chapterReleaseStamp = Regex("""[灵靈][|/^*_]{1,4}[梦夢][\"|/^*_]{1,4}首[!！|/^*_]{1,4}[发發]$""")
    private const val releaseStampSeparator = """[\t 　\[\]{}^|\\_*=#＃@%％+!！.'\x60·/-]"""
    private val decoratedInlinePublisherRelease = Regex(
        """(?<=\p{sc=Han})[灵靈]${releaseStampSeparator}{1,4}[梦夢]${releaseStampSeparator}{1,4}""" +
            """首${releaseStampSeparator}{1,4}[发發](?=\p{sc=Han})""",
    )
    private val euphemisticThreat = Regex("""找\p{sc=Han}{1,5}有点(逝)(?=…|——)""")
    private val rhymingClosingPronoun = Regex("""拳头(?:就|都)硬了(我)[。！？]$""")
    private val foodNounBeforeAttribution = Regex("""(?:抢|讨|找|买|拿|偷|留)[吃喝](的的)(?=\p{sc=Han}{0,4}(?:大人|孩子|小孩|女孩|男孩|家伙|哥哥|姐姐))""")
    private val comparesHairLength = Regex(
        """^以([他她])的头发长度[，,][^，,。！？]{1,16}也会(?:扯到|压到)[，,]\p{sc=Han}{2,9}(?:及腰|过肩|垂到腰间)的(?:长发|头发)""",
    )
    private val distributorDigitVariants = "虾斯鳍巴紦鸥鷗笼师伊鸸侕疑霖无無崎易覇"
    private val groupNumberHomophones = "另亦邬私岜事"
    private val namedScent = Regex("""特产($HAN{2,6}?)(?=的(?:气味|清香|香气|香味|味道))""")
    private val dialogueName = Regex("""^($HAN{2,4})\s*[:：]\s*[“「"]""")
    private val collectivePeople = Regex(
        """(?:[这那哪]一?|[一二三四五六七八九两几])(群)(?=(?:人|老头|老人|老者|孩子|小孩|娃娃|少年|少女|青年|男女|学生|客人|朋友|同学|同事|店家|读者|观众|妖怪|妖王|仙人|修士|道士|和尚|僧人|弟子|长老|师父))""",
    )
    private val relativeClausePossessor = Regex(
        """(?:凝视|盯着|看向|望向|注视|看着|打量)([他她])(?=[零一二两三四五六七八九十数多几0-9０-９]{1,5}年(?:没见|未见|不见)[\p{sc=Han}“”「」]{0,16}的(?:老师|师父|师傅|同学|同事|朋友|家人|长辈|姐姐|妹妹|哥哥|弟弟))""",
    )
    private val inferredRelative = Regex(
        """^\s*(?:那(?:就是|就有|说明|便是)|(?:这么|这样|如此)说来[，,]?)(?:有|是)?(?:个|一[个位])?""" +
            """(儿子|女儿|哥哥|姐姐|弟弟|妹妹)(?=[，,。！？；])""",
    )
    private val laterClarification = Regex(
        """^\s*(?:直到|等到)[^。！？\n]{1,60}才(?:让[^。！？\n]{1,12})?""" +
            """(?:理解|明白|弄清|知道)(?:了)?(?:事实|实情|真相|是怎么回事)""",
    )
    private val relatives = setOf("儿子", "女儿", "哥哥", "姐姐", "弟弟", "妹妹")
    private val hypotheticalSetting = Regex(
        """^(?:把这|这要是)?放到([他她])(?:那边|的世界)[，,][^。！？]{1,30}(?:说不过去|让人意外|也不足为奇)""",
    )
    private val recognizedVisitor = Regex("""(?:两人|他俩|她俩)一起来过[，,](?:老板|店长|掌柜)认识([他她])[。.]$""")
    private val greetedVisitor = Regex(
        """^[“「『](?:来了啊?|来啦|好久不见|欢迎回来)[，,][ \t　]*$HAN{1,7}?(小哥|先生|小姐|姑娘|夫人)(?=[，,。！？!”」』])""",
    )
    private val pairedSpeech = Regex("""^问[得的]$HAN{1,5}[，,]一个答[得的]""")
    private val repeatedComparison = Regex("""^$HAN{1,8}(?:似的|一样)""")
    private val recoverableSituation = Regex("""(?:尚且|还|仍)(?:能|可|可以|能够|有机会)(?:挽回|补救)[，,]$""")
    private val locativeObject = Regex("""^(?:远处|近处|前方|对面)一[头只条位人处个道辆座]""")
    private val pendingDecision = Regex("""(?:眼下|现在|此刻|目前|接下来)(?:最)?(?:需要|要做|该做|能做)$""")
    private val nextAction = Regex("""^去(?:面对|处理|寻找|解决|补救|调查|完成)""")
    private val splitNarrativeDash = Regex("""^([—─━])([$ENCLOSED])\1""")
    private val narrativeDashCue = Regex("""(?:只见|就见|便见|只听|就听)$""")
    private val interruptedAspect = Regex("""(?:来|说|去|看)(?:[罢壹玖][IVX]{2,8}[、\s]*)?$""")
    private val romanAspectStamp = Regex("""(?<=(?:来|说|去|看))[罢壹玖][IVX]{2,8}[、\s]{1,4}[^。！？“”\n]{6,32}?(?=着[。！？!?])""")
    private val coordinatedSubject = Regex("""^与$HAN{1,7}(?:都|均|俱)""")
    private val boundedGroupInvite = Regex("""[找搜蒐][^\p{sc=Han}\r\n]{0,5}[书書][^\p{sc=Han}\r\n]{0,5}[群峮羣][^\p{sc=Han}\r\n]{0,5}[:：]""")
    private val nameContinuation = "(?:却是|也是|哪里|闻言|听到|见状|抬手|转身|叹了|瞪大|笑道|开口|看了)"
    private val nameAtStart = Regex("""^([$surnames]$HAN{1,2})(?=$nameContinuation)""")
    private val nameAfterCodePrefix = Regex("""^($HAN)([$surnames]$HAN{1,2})(?=合上|关上|放下|抬手|转身)""")
    private val roomOwner = Regex("""(?:回到|来到|走进|赶到)([$surnames]$HAN{3})(?=的(?:房间|房里|房内|屋里|屋内|住处|洞府))""")
    private val refersBackToRoom = Regex("""(?:从|在|向|去)[他她其]的?(?:房里|房间|房内|屋里|屋内|住处|洞府)""")
    private val addingContactRepeatedName = Regex("""(?:有|已|刚|要)(添加)(\p{sc=Han}{2,4})[，,]\2""")
    private val placeAfterWatermark = Regex("""($HAN{1,5}?[洞山寺观殿阁谷楼])(?=[外内里中前后][，,。！？])""")
    private val personalPronouns = setOf("我", "你", "您", "他", "她", "它")
    private val onlineShoppingPlatform = Regex("""(?:在|从)$HAN{2,8}(上)(?=网购[，,。！？])""")
    private val supernaturalPhotography = Regex("""(念写)(?:了|出)?[一二三四五六七八九十两几0-9]{1,4}张[^。！？]{0,24}照片""")
    private val continuedDiscussion = Regex(
        """(?:继续|回到|延续)(\p{sc=Han}{2,6}?)(?=的(?:谈论|讨论|话题)(?:[呢吧啦呀])?(?:[，,。！？“”」]|$))""",
    )
    private val discussionTimeReferences = setOf("刚才", "之前", "先前", "方才")
    private val preservedWording = mapOf(
        ("精" to "进") to Regex("""精益求精[、，,]钻研(精)(?=取的精神)"""),
        ("人" to "绡") to Regex("""鲛(人)纱"""),
        ("兄" to "哥") to Regex("""师(兄)"""),
        ("哥" to "兄") to Regex("""师(哥)"""),
        ("心肺" to "肺腑") to Regex("""[“「][^”」\n]*(心肺)(?=之言[^”」\n]*[”」])"""),
        ("满" to "蛮") to Regex(
            """[“「『][^”」』\r\n]*?(?<![充装填塞堆坐挤放写盛铺占灌添排])(满)""" +
                """(?=\p{sc=Han}{1,6}的(?:[，,。！？…；][^”」』\r\n]*[”」』]|[”」』]))""",
        ),
        ("怎" to "这") to Regex("""[“「](?:可|但)?话是(怎)(?=样说[啦嘛呢呀吧][^”」\n]*[”」])"""),
        ("歰" to "涩") to Regex("""[“「][^”」\n]*(歰)(?=情[^”」\n]*[”」])"""),
        ("走" to "着") to Regex("""带(走)(?=\p{sc=Han}{1,8}(?:去到|去了|去往|走向))"""),
        ("寄" to "期") to Regex("""未来可(寄)"""),
        ("漏" to "空") to Regex("""钻了?(漏)子"""),
        ("知" to "只") to Regex("""不(知)是[^。！？；\r\n]{1,36}[，,]还是"""),
        ("象" to "像") to Regex("""(?:世尊|佛祖)金(象)(?=貌)"""),
        ("也" to "活") to Regex("""死(也)(?=不(?:肯|愿|敢|想|会|说|走|放|忘))"""),
        ("活" to "也") to Regex("""死(活)(?=不(?:肯|愿|敢|想|会|说|走|放|忘))"""),
        ("制" to "质") to Regex("""木(制)(?=小镇|城堡|房子|家具|柜子|桌椅|玩具|楼梯)"""),
        ("又" to "又被") to Regex("""(?i)^\s*P[.]?S[：:][^。！？\r\n]{0,48}猫[^。！？\r\n]{0,36}线(又)(?=咬了)"""),
        ("身" to "僧") to Regex("""老(身)(?=有一请|想问|有句话)"""),
        ("心" to "馨") to Regex("""温(心)(?=体贴[^。！？]{0,28}(?:心里暖|温水))"""),
        ("是" to "这") to Regex("""^(是)(?=让\p{sc=Han}{2,6}想到\p{sc=Han}{1,4}的那种(?:认真|神情|语气))"""),
        ("便" to "变") to Regex("""(便)(?=得寸进尺)"""),
        ("对" to "对那") to Regex("""(?:像|如同|等于)(对)(?=面黄肌瘦的人(?:说|讲|强调))"""),
        ("嗑" to "磕") to Regex("""(?:茶碗|茶杯|饭碗|酒杯)(?:往|朝)桌上一(嗑)(?=[，,。！？])"""),
        ("挠" to "撩") to Regex("""(?:春光|心痒)[^，,。！？]{0,8}[，,](?:好不|很是|十分)(挠)(?=人[。！？])"""),
        ("对" to "向") to Regex("""(?:减少糖分|低糖|无糖)面(对)(?=成人的(?:分类|系列|口味))"""),
        ("有" to "又") to Regex("""(?:回头|扭头|转头)看过去[，,]$HAN{2,14}(有)(?=坐在(?:预定|指定|各自)的?位置)"""),
        ("尽" to "尽管") to Regex("""(?:也|就|还|偏|都)(尽)(?=(?:惯着|宠着|纵着|由着)$HAN{1,12}[，,](?:居然|竟然|真的|甚至))"""),
        ("双" to "满") to Regex("""(双)(?=脸通红地(?:过来|走来|冲过来))"""),
        ("来碗" to "碗来") to Regex("""端起(来碗)(?=[，,](?:大口|小口)(?:吃|喝))"""),
        ("茗" to "抿") to Regex("""(茗)(?=着咖啡)"""),
        ("查" to "察") to Regex("""微不可(查)(?=[，,。！？]|$)"""),
        ("咪" to "咪委员") to Regex("""猫(咪)(?=会(?:的)?首席)"""),
        ("吉" to "金") to Regex("""(?:金羽|羽毛)[^。！？]{2,25}(吉)(?=光闪耀[、，,]金芒)"""),
        ("耶" to "耶和") to Regex("""沙(耶)(?=美奈(?:都|也|便|就))"""),
        ("疑" to "凝") to Regex("""(疑)(?=思(?:片刻|半晌|一阵|良久)[^。！？]{0,45}不知[^。！？]{0,12}真假)"""),
        ("眼" to "胸") to Regex("""(?:双手|两手)(?:交叉|交叠|合十|抬起)(?:摆|放|举|停)在(眼)(?=前)"""),
        ("了" to "他") to Regex("""(?:问|说|讲|提|谈)起(了)(?=来龙去脉|缘由|由来|始末)"""),
        ("了" to "她") to Regex("""(?:问|说|讲|提|谈)起(了)(?=来龙去脉|缘由|由来|始末)"""),
        ("添加" to "加了") to addingContactRepeatedName,
        ("嘛" to "吗") to Regex("""(嘛)(?=[？?])"""),
        ("吗" to "嘛") to Regex("""(吗)(?=[？?])"""),
        ("人" to "钱") to Regex("""^(人)(?=也别想了[，,][^。！？]{1,16}黑吃黑)"""),
        ("润" to "闰") to Regex("""敖(润)"""),
        ("闰" to "润") to Regex("""敖(闰)"""),
        ("他" to "她") to Regex("""随着(他)的动作(?:瞬间|顷刻|飞速)?破碎[，,][^。！？]{1,28}变回"""),
        ("她" to "他") to Regex("""随着(她)的动作(?:瞬间|顷刻|飞速)?破碎[，,][^。！？]{1,28}变回"""),
        ("已" to "就") to Regex("""生来(已)(?=有(?:叫|名为|姓名|名字))"""),
        ("脸" to "颊") to Regex("""双(脸)(?=通红|泛红|绯红|绷紧|鼓起)"""),
        ("铁" to "") to Regex("""(?:[这那](?:一块|一|块)?|一块)(铁)(?=[定锭]子)"""),
        ("当" to "任") to Regex("""担(当)(?=助教|老师|班主任|教员|顾问|教官|主讲|主持人)"""),
        ("请" to "觐") to Regex("""(请)(?=见(?:神明|尊者|陛下|皇帝|国王)(?:之前|前)(?:的|先|要))"""),
        ("萝" to "洛") to Regex("""(?:穿|换上|脱下|买|一[件条套])(萝)(?=裙)"""),
        ("鱼" to "锭") to Regex("""[一二两三四五六七八九十几数多][条尾]金(鱼)"""),
        ("口" to "嘴") to Regex("""(口)(?=角(?:歪斜|下垂|抽搐))"""),
        ("杀" to "弑") to Regex("""(杀)(?=主|君|父|母|师)"""),
        ("橘" to "局") to Regex("""(?:进|蹲|送进|关进)(橘)(?=子)"""),
        ("问" to "问说") to Regex("""(?:询|追|反|发|质)(问)(?=[，,:：]\s*[“「『])"""),
        ("问" to "问道") to Regex("""(?:询|追|反|发|质)(问)(?=[，,:：]\s*[“「『])"""),
        ("啊" to "了") to Regex("""(啊)(?=[！!?？…。]*[”」』])"""),
        ("在" to "") to Regex("""(在)(?=(?:骑|乘|坐|走|跑)[^，,。！？]{1,12}(?:到|进|回)了\p{sc=Han}{1,7}后[，,])"""),
        ("说" to "错") to Regex("""就不(说)了(?=[，,；]问题(?:在于|是))"""),
        ("弃" to "夷") to Regex("""鄙(弃)(?=的(?:目光|眼神|神色))"""),
        ("能" to "") to Regex("""(?:意味着|代表|表明)(能)(?=出(?:来|去)就(?:是|不是|算|不算))"""),
        ("容" to "让") to Regex("""[，,](容)\p{sc=Han}{2,5}飞过[，,]在[^。！？]{1,8}经过的刹那"""),
        ("得" to "都") to Regex("""大把(得)有(?=[。！？，”」]|$)"""),
        ("能" to "她能") to Regex("""^\s*(能)(?=把握的(?:距离|尺度)[只仅]在)"""),
        ("能" to "他能") to Regex("""^\s*(能)(?=把握的(?:距离|尺度)[只仅]在)"""),
        ("合" to "和") to Regex("""总(合)(?=[。！？；，,”」』]|是[，,]?[0-9０-９一二三四五六七八九十百]|$)"""),
        ("押" to "压") to Regex("""(押)(?=错|对|中|注|了注)"""),
        ("漂" to "飘") to Regex("""(漂)(?=浮)"""),
        ("飘" to "漂") to Regex("""(飘)(?=浮)"""),
        ("过" to "") to Regex("""(?:寄|送|递|捎|传)(过)(?=去(?:信[件封函]|包裹|礼物|东西|资料))"""),
        ("蹲" to "蜷") to Regex("""(蹲)(?=伏)"""),
        ("伏" to "") to Regex("""蹲(伏)(?=在|着|于|下来)"""),
        ("匠" to "父") to Regex("""师(匠)"""),
        ("迈" to "码") to Regex("""[$DIGIT](迈)(?=[\s，,。！？”」]|$)"""),
        ("不" to "不太") to Regex("""(不)(?=了解)"""),
        ("愤" to "忿") to Regex("""不(愤)(?=道[：:]|道[，,。！？]|道$)"""),
        ("个" to "") to Regex(
            """(?:气|冻|累|吓|笑|忙|哭|打|骂|揍|弄)得(个)(?=七窍生烟|眼冒金星|鼻青脸肿|人仰马翻|两眼发黑|魂飞魄散|不省人事)""",
        ),
        ("经" to "经历") to Regex("""(经)(?=九九之难|百般磨难|千辛万苦)"""),
        ("经" to "历") to Regex("""(经)(?=九九之难|百般磨难|千辛万苦)"""),
        ("的" to "做") to Regex("""或是陪着\p{sc=Han}{1,12}(的)(?=(?:政治|外交|礼仪)任务)"""),
        ("麻瓜" to "发麻") to Regex("""(?:有些|显得|一脸)(麻瓜)(?=(?:的|地)?(?:挠|抓|望|瞪|摇))"""),
        ("瓜" to "爪") to Regex("""有[点些]麻(瓜)(?=[，,。！？]|$)"""),
        ("正" to "平") to Regex("""(?:抬手|双手|一手|把手)(正)(?=放在)"""),
        ("火" to "") to Regex("""(?:分开|分别|重逢|相处)后(火)(?=热度(?:上升|下降|恢复))"""),
        ("印" to "映") to Regex("""(?:[霞日月]光|彩霞|晚霞)[^。！？]{0,12}照(印)(?=在)"""),
        ("阿" to "亚") to Regex("""(阿)(?=马逊(?:上|网购|购物|买|下单))"""),
        ("添加" to "天使") to addingContactRepeatedName,
        ("就" to "蘸") to Regex("""[^\s，,。！？](就)(?=(?:馒头|窝头|面包|米饭|烧饼)吃)"""),
        ("得" to "地") to Regex("""意外(得)(?=费时间|礼貌|热情|耐心|安静|顺利)"""),
        ("要" to "") to Regex("""(?:与|同|跟)(?:孩子们?|小朋友们?|学生们?)(要)(?=有(?:灵活|清醒|耐心|准备|分寸|原则))"""),
        ("表" to "外") to Regex("""(表)壳(?:又|更|很|也|变得)?脆"""),
        ("陪衬" to "搭配") to Regex("""(?:其他|其余|别的)(陪衬)(?=的(?:大小|颜色|尺寸|款式))"""),
        ("鼙鼓" to "屁股") to Regex("""(?:(?<=大)(?=鼙鼓电视)|(?:打|拍|敲)了?(?:[一两三四五六七八九几]|好几)下)(鼙鼓)"""),
        ("下" to "") to Regex("""怀疑(下)(?=[他她你我](?:家|说的|是不是|到底))"""),
        ("幅" to "副") to Regex("""(?:[这那]一?|一)(幅)(?=模样|样子|场面|意随心动的模样)"""),
        ("幅" to "幕") to Regex("""[这一那](幅)(?=场面)"""),
        ("副" to "对") to Regex("""[一两二三四五六七八九几](副)(?=[红彩宫纱纸]?灯笼|耳环|筷子|手套)"""),
        ("蔡" to "才") to Regex("""(?:国王|君王)(蔡)(?=礼佛[。！”」]|$)"""),
        ("戴" to "髯") to Regex("""鹤发(戴)(?=须眉)"""),
        ("阿玛" to "亚马") to Regex("""(阿玛)(?=逊(?:上|网购|购物))"""),
        ("即" to "既") to Regex("""[：:][“「](即)(?=是天生地养)"""),
        ("蛐蛐" to "区区") to Regex("""(蛐蛐)\p{sc=Han}{2,5}(?=想(?:看到|知道|偷看).{0,6}纯属想多了)"""),
        ("刻印" to "印记") to Regex("""铭刻(刻印)(?=的(?:绷带|阵法|符文))"""),
        ("了" to "吧") to Regex(
            """(?:(?:(?:开始|该)商量下|就不(?:好|行|妥))(?=了(?:[。！？][”」]|[，,][^。！？]{1,16}毕竟))|""" +
                """算了[，,][^，,。！？]{0,24}[，,]还是让[^，,。！？]{1,18}去做(?=了(?:[。！？；”」]|$)))(了)""",
        ),
        ("夹心" to "邪神") to Regex("""(夹心)(?=酱飞踢)"""),
        ("似" to "死") to Regex("""安详(似)(?=了(?:[。！？，”」]|$))"""),
        ("来" to "了") to Regex("""(?:摘|取|拿|放|垂)下(来)(?=(?:\p{sc=Han}{0,3}(?:兜帽|围裙|帽子|面纱|手套)|(?:左|右|双)?手)[，,。！？])"""),
        ("对" to "") to Regex("""(?:就像|好比|犹如|无异于)(对)(?=面黄肌瘦的(?:人|孩子|老人|病人)(?:说|讲|提|劝))"""),
        ("墙" to "窗") to Regex("""透过门(墙)(?=扫了眼|看了眼|瞧了眼|望向)"""),
        ("戴" to "霜") to Regex("""鹤发(戴)(?=须眉)"""),
        ("志" to "准") to Regex("""(?:十分|非常|极其)标(志)(?=的三段笑)"""),
        ("嘴生" to "满嘴") to Regex("""(嘴生)(?=脚气)"""),
        ("可" to "了") to Regex("""抿(可)(?=口(?:热茶|茶|奶茶|汤|果汁)(?:[，,。！？]|$))"""),
        ("内" to "呐") to Regex("""[“「](内)(?=[，,](?:我说|你说|那个|对了))"""),
        ("炖" to "火") to Regex("""吃(炖)(?=锅(?:怎么样|吗|吧|[，,。！？]))"""),
        ("帚" to "蕾") to Regex("""师父赛(帚)(?=押错(?:那样|这样))"""),
        ("丈育" to "文盲") to Regex("""半个(丈育)(?=的)"""),
        ("着" to "地") to Regex("""享受(着)(?=眯起(?:来)?眼睛[，,])"""),
        ("坨" to "团") to Regex("""[一两几](坨)(?=$HAN{1,8})"""),
        ("哪" to "那") to Regex("""(?:借用|租用|挑了|选了)(哪)(?=家$HAN{1,8}的)"""),
        ("震" to "振") to Regex("""精神一(震)(?=[，,。！？])"""),
        ("布" to "铺") to Regex("""(?:女仆|守卫|士兵|人群|卫兵)[^，,。！？]{0,14}[，,](?:重新|很快|已经)?(布)(?=满)"""),
        ("臭" to "臭味") to Regex("""(?:汗|猪|羊|狗)(臭)(?=(?:盖|遮|掩|冲洗|覆盖|洗)[掉住去])"""),
        ("把" to "柄") to Regex("""[$DIGIT](把)(?=$HAN{0,10}(?:剑|刀|长矛|匕首))"""),
        ("陀" to "驼") to Regex("""狮(陀)(?=[国國岭嶺洞城山])"""),
        ("州" to "洲") to Regex("""东胜神(州)"""),
        ("星辰" to "明月") to Regex("""(星辰)(?=胸章|徽章)"""),
        ("明月" to "星辰") to Regex("""(明月)(?=胸章|徽章)"""),
        ("形" to "行") to Regex("""(形)(?=色匆匆)"""),
        ("仅" to "只") to Regex("""(仅)(?=是)"""),
        ("敢" to "敢弄") to Regex("""(?:正常|一般)(?:建筑|工程|房屋)(敢)(?=这个质量[，,]验收)"""),
        ("膛" to "脯") to Regex("""挺(?:了挺|起)[^，,。！？]{0,24}胸(膛)"""),
        ("温" to "贴") to Regex("""(温)(?=心体贴[^。！？]{0,28}(?:心里暖|温水))"""),
        ("猴" to "猴子") to Regex("""(?:来|去)看看(猴)(?=[，,。！？])"""),
        ("娅" to "") to Regex("""柯蕾(娅)(?=诺尔)"""),
        ("光" to "球") to Regex("""吸引(?:了)?(?:人|众人|大家)(?:的)?眼(光)"""),
        ("煽" to "扇") to Regex("""吹风(煽)(?=火)"""),
        ("后" to "后代") to Regex("""(?:没|有)个(后)(?=可怎么行|才好|也好)"""),
        ("系" to "") to Regex("""[黑白红黄蓝绿紫棕粉金银灰]色(系)(?=头发|衣服|装扮|发色)"""),
        ("整齐" to "齐整") to Regex("""(整齐)(?=的(?:车队|队伍|行列|帐篷))"""),
        ("还" to "也") to Regex("""把$HAN{1,6}拉满(还)(?=要(?:半个|等|等上|[一两三四五六七八九十几]))"""),
        ("杀" to "打") to Regex("""一通乱(杀)"""),
        ("我" to "得") to Regex("""闲适自(我)(?=的感觉|的样子|的模样)"""),
        ("过" to "了") to Regex("""(?:分担|承担)(过)(?=压力后|责任后)"""),
        ("造" to "吃") to Regex("""猛(造)(?=(?:自助区|餐厅|食堂|桌上)的(?:餐点|食物|饭菜|点心))"""),
        ("说" to "") to Regex("""(?:提示|提醒|交代)(说)(?=[，,：:])"""),
        ("于" to "") to Regex("""不敢(于)(?=$HAN)"""),
        ("卡" to "票") to Regex("""(?:买票|进站|过闸)[，,]刷(卡)(?=机[，,](?:上车|进站|出站))"""),
        ("淅" to "窸") to Regex("""(淅)(?=索声)"""),
        ("笔" to "扇") to Regex("""(?:拿|捧|握|提)着(?:个|一套)?纸(笔)"""),
        ("这" to "着") to Regex("""看(这)(?=$HAN{1,6}一样的$HAN{1,8}(?:露出|露着|站着|站在|抬头|对着|看着))"""),
        ("拱" to "供") to Regex("""(拱)(?=(?:了|完|过)?火(?:的|[，,。！？]|$))"""),
        ("联通" to "犯罪") to Regex("""警卫[^，,。！？]{0,8}打击(联通)(?=了[。！？]|[，,。！？]|$)"""),
    )
    private val quantifiedNegation = Regex("""(?:许多|很多|不少)(?=[未没]能(?:付诸|实现|兑现|完成|做到))""")
    private val approximateDuration = Regex("""(?:将[$ENCLOSED]?近|接近|约|近)([$DIGIT]{1,6})(?=年|个月|天|周|小时)""")
    private val interruptedMannerIdiom = Regex("""个天翻[0-9０-９$ENCLOSED]?地覆""")
    private val embeddedSearchLabel = Regex("""搜[索嗦][＊*>〉<〈]{1,4}[:：](?=\p{sc=Han})""")

    fun primary(
        inputs: List<AiPurifyInput>,
        rules: List<AiPurifyRuleCandidate>,
        bookWatermarks: AiPurifyBookWatermarks? = null,
        bookStart: Boolean = false,
    ): AiPurifyPlan {
        val rows = inputs.associateBy { it.id }
        val watermarkEvidence = bookWatermarks?.takeIf { it.hasGroupNumbers }
        fun losesAttestedTerm(edit: AiPurifyEdit) =
            bookWatermarks?.removesAttestedTerm(rows.getValue(edit.id), edit) == true
        val proposed = rules.distinct().mapNotNull { rule ->
            val row = rows[rule.id] ?: return@mapNotNull null
            val inferred = if (rule.type.isNullOrBlank()) inferUntypedTypo(row, rule) else null
            val modelEdits = locate(row, rule).ifEmpty { listOfNotNull(inferred) }
            val groupEdits = verifiedNumericGroupDraft(row, rule)
            val located = if (groupEdits.isEmpty()) modelEdits else (modelEdits + groupEdits).distinct()
            val eligible = located.filterNot(::losesAttestedTerm)
            val edits = eligible.filterNot {
                AiPurifySourceEvidence.preservesSentenceFinalEmphasis(row, it) ||
                    AiPurifySourceEvidence.preservesIdentityModifier(row, it) ||
                    AiPurifySourceEvidence.preservesFallingAction(row, it)
            }
            val alternative = tailAlternative(row, rule)
            if (located.isNotEmpty() && edits.isEmpty() && alternative == null) return@mapNotNull null
            val observations = reviewObservations(row, rule, edits, alternative, inputs) +
                listOfNotNull("同书多次使用这一名称或术语，保留原词".takeIf { eligible.size < located.size }) +
                listOfNotNull("首轮缺少类型，原文可定位这处小改动，请检查它是否确为错漏".takeIf { inferred != null && inferred in edits })
            AiPurifyReviewTicket(
                key = "", rowId = rule.id, draft = rule, edits = edits,
                tailAlternative = alternative, observations = observations,
            )
        }
        val footers = inputs.mapNotNull(::encodedFooter).associateBy { it.id }
        // An inferred type is eligible for review, while only typed proposals can corroborate other edits.
        val proposedEdits = proposed.flatMap { ticket ->
            ticket.edits.filterNot { it.type == "typo" && ticket.draft.type.isNullOrBlank() }
        }.distinct()
        val knownPositions = proposedEdits.groupBy { it.id }
        val headerEdits = watermarkEvidence?.takeIf { bookStart }?.headerEdits(inputs).orEmpty()
        val labeledBookCodes = if (watermarkEvidence == null) emptySet() else inputs.flatMap { row ->
            (watermarkEvidence.confirmLabeledNumbers(row) + watermarkEvidence.confirmStampedNumbers(row, distributorNumberStamp))
                .filter { edit ->
                    (!protected(row, edit, mixed = true) || verifiedChapterCaptionPrefix(row, edit)) &&
                        quoteDefect(row.input.removeRange(edit.start, edit.end)) <= quoteDefect(row.input)
                }
        }.toSet()
        val knownNumbers = if (watermarkEvidence == null) emptyList() else {
            val untyped = rules.filter { it.type.isNullOrBlank() && (it.old?.length ?: 0) >= 9 }.groupBy { it.id }
            inputs.flatMap { row ->
                val anchored = knownPositions[row.id].orEmpty() + untyped[row.id].orEmpty().flatMap { rule ->
                    locate(row, rule.copy(type = "noise"), confirmedRun = true)
                }
                watermarkEvidence.confirmProposedNumber(row, anchored) { edit ->
                    joinedPhrase(row, edit, inputs) != null
                }.takeUnless { edits -> edits.any { protected(row, it) || removesEstablishedText(row, it, inputs) } }.orEmpty()
            } + watermarkEvidence.confirmParagraphPrefixes(inputs) { row, edit ->
                val startsWord = wordStartingWithUnit.containsMatchIn(row.input.substring(edit.end))
                !protected(row, edit, quantityIsParticle = startsWord) && !removesEstablishedText(row, edit, inputs)
            } + watermarkEvidence.confirmParagraphSuffixes(inputs) { row, edit ->
                !protected(row, edit) && !removesEstablishedText(row, edit, inputs)
            }
        }.plus(labeledBookCodes).plus(watermarkEvidence?.let { proof ->
            inputs.mapNotNull(proof::confirmIllustrationHost)
        }.orEmpty()).map { edit ->
            val row = rows.getValue(edit.id)
            val complete = publisherNumberBeforeDialogue(row) ?: verifiedPinyinGroupBeforeLocation(row)
            if (complete != null && complete.start <= edit.start && complete.end >= edit.end &&
                complete.old.length > edit.old.length
            ) complete else edit
        }.distinct()
        val placeChecks = AiPurifySourceEvidence.scenePlaceChecks(inputs)
        val confirmedPlaces = placeChecks.keys.filter { edit ->
            val row = rows.getValue(edit.id)
            !protected(row, edit) && AiPurifySourceEvidence.confirmsContinuedDeparture(row, edit, inputs)
        }
        val boundedWatermarks = inputs.flatMap { verifiedCodeInsideWord(it, inputs).toList() }
            .filterNot { edit ->
                headerEdits.any { it.id == edit.id } || labeledBookCodes.any { confirmed ->
                    confirmed.id == edit.id && confirmed.start <= edit.start && confirmed.end >= edit.end
                }
            }
        val wordingById = inputs.associate { row -> row.id to AiPurifySourceEvidence.wordingSuggestions(row) }
        val localFacts = (sourceConfirmed(inputs, proposedEdits, footers.values, rules, wordingById) + confirmedPlaces)
            .filterNot { edit -> headerEdits.any { it.id == edit.id } || knownNumbers.any(edit::overlaps) }
        val sourceFacts = (localFacts +
            headerEdits + knownNumbers.filterNot { edit -> headerEdits.any { it.id == edit.id } })
            .filterNot { edit -> boundedWatermarks.any(edit::overlaps) }
            .plus(boundedWatermarks)
            .map { edit ->
                val row = rows.getValue(edit.id)
                val complete = completeGroupLinkDelimiters(row, edit, inputs)
                includeConfirmedLeadingGroupMark(row, complete, knownPositions[edit.id].orEmpty(), inputs)
            }
            .filterNot(::losesAttestedTerm)
            .distinct()
        val sourceFactsById = sourceFacts.groupBy { it.id }
        fun coveredBySource(edit: AiPurifyEdit): Boolean {
            val facts = sourceFactsById[edit.id].orEmpty()
            val row = rows.getValue(edit.id)
            return facts.any { edit.overlapsOrDuplicatesInsertion(it) ||
                AiPurifySourceEvidence.deletesEquivalentRepeatedWording(row, it, edit) } ||
                deletesWordAcrossStampedCode(row, edit, facts)
        }
        val independentlyChecked = proposedEdits.filter { edit ->
            val row = rows.getValue(edit.id)
            sourceFacts.any(edit::sameChange) || verifiedMarker(row, edit, inputs) || verifiedWithSource(row, edit, inputs)
        }.toHashSet()
        val identityChecks = AiPurifySourceEvidence.characterIdentityChecks(inputs).filterKeys { !losesAttestedTerm(it) }
        val reviewEvidence = AiPurifySourceEvidence.characterSpellingChecks(inputs) +
            identityChecks.mapValues { it.value.evidence } + placeChecks + AiPurifySourceEvidence.characterRoleChecks(inputs) +
            AiPurifySourceEvidence.syntaxReviewChecks(inputs).filterKeys { !protected(rows.getValue(it.id), it) }
        val localChecks = (sourceReviewChecks(inputs, wordingById) + reviewEvidence.keys).filterNot { edit ->
            edit.id in footers || coveredBySource(edit) || knownPositions[edit.id].orEmpty().any(edit::overlaps) ||
                losesAttestedTerm(edit)
        }.map { edit ->
            val row = rows.getValue(edit.id)
            val draft = AiPurifyRuleCandidate(edit.id, edit.type, edit.old, edit.new)
            val ticket = localTicket(
                row, AiPurifyReviewTicket("", edit.id, draft, listOf(edit), null, emptyList(), true), edit, inputs,
            )
            val evidence = reviewEvidence[edit]
            if (evidence == null) ticket else ticket.copy(observations = ticket.observations + evidence)
        }
        val draftAccepted = proposedEdits.filter { edit ->
            edit.id !in footers && (edit in independentlyChecked || direct(rows.getValue(edit.id), edit)) &&
                !coveredBySource(edit)
        }
        val accepted = nonOverlapping(draftAccepted + footers.values.filterNot { edit ->
            sourceFacts.any(edit::overlaps)
        } + sourceFacts)
        val byId = accepted.groupBy { it.id }
        val acceptedSet = accepted.toHashSet()
        val unsettledDrafts = proposed.filter { ticket ->
            if (ticket.edits.isNotEmpty()) return@filter true
            val row = rows.getValue(ticket.rowId)
            needsUnlocatedReview(row, ticket) &&
                !repeatsNeighborAtVerifiedCode(row, ticket.draft, boundedWatermarks) &&
                !matchesSourceWording(row, ticket.draft, sourceFactsById[row.id].orEmpty())
        }
        val reviewIds = unsettledDrafts.filter { ticket ->
            ticket.edits.isEmpty() || ticket.edits.any { it !in acceptedSet && !coveredBySource(it) }
        }
            .mapTo(linkedSetOf()) { it.rowId }
        localChecks.mapTo(reviewIds) { it.rowId }
        inputs.forEach { row ->
            if (row.id in footers) return@forEach
            val applied = byId[row.id]
            val cleaned = if (applied.isNullOrEmpty()) row.input else apply(row.input, applied) ?: row.input
            if (cues(row.copy(input = cleaned)).isNotEmpty()) reviewIds.add(row.id)
        }
        reviewIds.removeAll(footers.keys)
        val actualTails = proposed.mapNotNull { ticket ->
            ticket.tailAlternative?.takeIf { edit ->
                rows.getValue(edit.id).input.getOrNull(edit.start - 1) in "。！？".toList()
            }
        }
        val supported = actualTails + prefixEvidence(inputs, proposed) + boundaryRuns(inputs, proposedEdits) +
            proposedEdits.groupBy { it.id }.flatMap { (id, edits) ->
            val row = rows.getValue(id)
            mixedWatermark(row, edits) + numericRun(row, edits, inputs)
        }
        val tickets = (unsettledDrafts.filter { it.rowId in reviewIds }.flatMap { ticket ->
            val row = rows.getValue(ticket.rowId)
            if (ticket.edits.isEmpty()) return@flatMap listOf(ticket)
            val unsettled = ticket.edits.filterNot { it in acceptedSet && it in independentlyChecked ||
                coveredBySource(it) }
            if (unsettled == ticket.edits && unsettled.size == 1) listOf(ticket)
            else unsettled.map { localTicket(row, ticket, it, inputs) }
        } + localChecks).distinctBy { ticket ->
            (ticket.edits.singleOrNull() ?: ticket.draft) to ticket.tailAlternative
        }.mapIndexed { index, candidate ->
            val evidence = candidate.edits.singleOrNull()?.let(reviewEvidence::get)
            val ticket = if (evidence != null && !candidate.sourceProof) {
                candidate.copy(sourceProof = true, observations = candidate.observations + evidence)
            } else candidate
            if (ticket.edits.any { edit -> supported.any(edit::sameChange) }) {
                ticket.copy(key = "p${index + 1}", observations = ticket.observations + "同段污染形态或相邻段落支持这部分删除")
            } else if (ticket.sourceProof) {
                ticket.copy(key = "p${index + 1}", observations = ticket.observations + "原文句式或相邻段落有独立线索，请结合上下文确认")
            } else ticket.copy(key = "p${index + 1}")
        }
        return AiPurifyPlan(accepted, reviewIds, tickets, nonOverlapping(supported), sourceFacts, rules, labeledBookCodes,
            identityChecks)
    }

    private fun repeatsNeighborAtVerifiedCode(
        row: AiPurifyInput,
        draft: AiPurifyRuleCandidate,
        verifiedCode: List<AiPurifyEdit>,
    ): Boolean {
        if (draft.type !in setOf("ad", "noise")) return false
        val replacement = draft.new?.takeIf { it.length in 1..6 && it.all(::isHan) } ?: return false
        return verifiedCode.any { code ->
            code.id == row.id && code.old == draft.old &&
                row.input.indexOf(code.old) == code.start && row.input.indexOf(code.old, code.start + 1) < 0 &&
                (row.input.startsWith(replacement, code.start - replacement.length) ||
                    row.input.startsWith(replacement, code.end))
        }
    }

    private fun matchesSourceWording(row: AiPurifyInput, draft: AiPurifyRuleCandidate, sourceFacts: List<AiPurifyEdit>): Boolean {
        if (!draft.type.isNullOrBlank() && draft.type != "typo" || sourceFacts.isEmpty()) return false
        val old = draft.old?.takeIf { it.isNotEmpty() } ?: return false
        val new = draft.new ?: return false
        val start = row.input.indexOf(old)
        if (start < 0 || row.input.indexOf(old, start + 1) >= 0) return false
        val end = start + old.length
        val covered = sourceFacts.filter { it.type == "typo" && it.start >= start && it.end <= end }
            .map { it.copy(start = it.start - start) }
        if (covered.isEmpty()) return false
        val corrected = apply(old, covered) ?: return false
        if (corrected == new) return true
        if (draft.type != "typo") return false
        val omitted = deletedRanges(corrected, new)?.singleOrNull() ?: return false
        if (omitted.first != omitted.last || corrected[omitted.first] !in "也还仍才") return false
        val particle = AiPurifyEdit(row.id, start + omitted.first, corrected[omitted.first].toString(), "", "typo")
        return keepsColloquialWording(row.copy(input = row.input.replaceRange(start, end, corrected)), particle)
    }

    private fun needsUnlocatedReview(row: AiPurifyInput, ticket: AiPurifyReviewTicket): Boolean {
        if (ticket.tailAlternative != null) return true
        if (titleLine.containsMatchIn(row.input)) return false
        val text = row.input.trim()
        if (text.startsWith("<img ", ignoreCase = true) && structural.matches(text)) return false
        val draft = ticket.draft
        if (draft.type != "typo" || draft.old.isNullOrEmpty() || draft.new == null) return true
        if (draft.old == draft.new) {
            val start = row.input.indexOf(draft.old)
            return draft.old.length in 2..16 && draft.old.all(::isHan) &&
                start >= 0 && row.input.indexOf(draft.old, start + 1) < 0
        }
        val oldLetters = draft.old.filter { it.isLetterOrDigit() }
        val newLetters = draft.new.filter { it.isLetterOrDigit() }
        // A deliberately masked name has no source-supported character to substitute for X.
        if (oldLetters.startsWith('X') && oldLetters.length in 3..7 && oldLetters.drop(1).all(::isHan) &&
            newLetters.length == oldLetters.length && isHan(newLetters.first()) &&
            newLetters.drop(1) == oldLetters.drop(1) && row.input.contains(draft.old)
        ) return false
        return oldLetters != newLetters
    }

    private fun verifiedMarker(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (edit.type != "noise" || edit.new.isNotEmpty()) return false
        val marker = edit.old.singleOrNull() ?: return false
        return marker == '\uFFFD' || enclosed.matches(edit.old) &&
            isHan(row.input.getOrNull(edit.start - 1)) && isHan(row.input.getOrNull(edit.end)) &&
            joinedPhrase(row, edit, inputs) != null
    }

    private fun verifiedWithSource(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (edit.type == "typo" && edit.new.isNotEmpty()) {
            return fixedWordEvidence(row, edit, inputs) || confirmsMissingNameCharacter(row, edit, inputs)
        }
        if (edit.type != "noise" || edit.new.isNotEmpty() || !row.wholeParagraph || edit.old.length < 6 ||
            edit.old.count(::unusualMark) == 0 || ordinaryProseRun.containsMatchIn(edit.old) ||
            edit.old.any { it in "。！？“”「」" }
        ) return false
        val before = row.input.substring(0, edit.start)
        val after = row.input.substring(edit.end)
        val onlyQuotedInterjection = before.firstOrNull() in "“「".toList() &&
            before.lastOrNull() in "！？".toList() && before.length <= 5 && after in setOf("”", "」") &&
            bracketedNumeral.containsMatchIn(edit.old) && enclosed.findAll(edit.old).take(2).count() == 2
        if (onlyQuotedInterjection) return true
        val repeatedWord = before.takeLast(1) + after.take(1)
        return repeatedWord.length == 2 && repeatedWord.all(::isHan) && repeatedWord in after.drop(1).take(16) &&
            (edit.old.count(::unusualMark) >= 2 || latinFragment.findAll(edit.old).take(2).count() == 2)
    }

    private fun confirmsMissingNameCharacter(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (!row.wholeParagraph || edit.start != 1 || edit.old.length != 1 || edit.new.length != 2 ||
            !edit.new.startsWith(edit.old) || row.input.firstOrNull() !in surnames.toList()
        ) return false
        val following = entityContinuation.find(row.input.substring(edit.end))?.value ?: return false
        val complete = row.input.first() + edit.new
        val abbreviated = row.input.take(edit.end)
        val nearby = inputs.filter { it.id != row.id && kotlin.math.abs(it.id - row.id) <= 3 }
        return nearby.any { it.input.startsWith(complete + following) } &&
            inputs.count { it.id != row.id && complete in it.input } >= 3 &&
            inputs.none { it.id != row.id && it.input.startsWith(abbreviated + following) }
    }

    fun reviewInputs(inputs: List<AiPurifyInput>, plan: AiPurifyPlan): List<AiPurifyReviewRow> {
        val tickets = plan.tickets.groupBy { it.rowId }
        val accepted = plan.accepted.groupBy { it.id }
        return inputs.filter { it.id in plan.reviewIds }.map { row ->
            AiPurifyReviewRow(row, cues(row), accepted[row.id].orEmpty(), tickets[row.id].orEmpty())
        }
    }

    fun permitsDiscoveredReviewPatch(
        row: AiPurifyInput,
        rule: AiPurifyRuleCandidate,
        inputs: List<AiPurifyInput>,
        compareWording: Boolean = false,
    ): Boolean {
        val edits = locate(row, rule, keepCodedSpans = true)
        return edits.isNotEmpty() && edits.all { edit ->
            edit.type != "typo" || edit.old.length <= 1 || edit.new.length <= 1 ||
                compareWording && isWholeWordReplacement(edit) ||
                hasWordEvidence(row, edit, inputs) || AiPurifySourceEvidence.confirmsReplacement(row, edit)
        }
    }

    fun additionalConfirmsTicket(
        row: AiPurifyInput,
        ticket: AiPurifyReviewTicket,
        proposals: List<AiPurifyRuleCandidate>,
    ): Boolean {
        if (ticket.edits.isEmpty() || proposals.isEmpty()) return false
        val anchored = proposals.flatMap { locate(row, it, keepCodedSpans = true) }
        return ticket.edits.all { edit ->
            val sameScope = anchored.filter(edit::overlaps)
            sameScope.isNotEmpty() && sameScope.all(edit::sameChange)
        }
    }

    fun finish(
        inputs: List<AiPurifyInput>,
        plan: AiPurifyPlan,
        review: AiPurifyReviewReply,
        bookWatermarks: AiPurifyBookWatermarks? = null,
        wordingChecks: MutableList<AiPurifyWordingCheck>? = null,
    ): List<AiPurifyEdit> {
        val rows = inputs.associateBy { it.id }
        val watermarkEvidence = bookWatermarks?.takeIf { it.hasGroupNumbers }
        fun losesAttestedTerm(edit: AiPurifyEdit) =
            bookWatermarks?.removesAttestedTerm(rows.getValue(edit.id), edit) == true
        // Conflicting decisions for the same ticket leave that proposal for the local fallback.
        val decisions = review.decisions.orEmpty().filterNotNull().distinct().groupBy { it.key }
        val vetoed = mutableListOf<AiPurifyEdit>()
        val kept = mutableListOf<AiPurifyEdit>()
        val sourceApproved = mutableListOf<AiPurifyEdit>()
        val draftsByRow = plan.drafts.groupBy { it.id }
        val draftNoise = mutableMapOf<Int, List<AiPurifyEdit>>()
        fun noiseDrafts(row: AiPurifyInput) = draftNoise.getOrPut(row.id) {
            draftsByRow[row.id].orEmpty().flatMap { locate(row, it, keepCodedSpans = true) }
                .filter { it.type == "noise" && it.new.isEmpty() }.distinct()
        }
        val ticketsByRow = plan.tickets.groupBy { it.rowId }
        fun adjustsSourceBackedInsertion(ticket: AiPurifyReviewTicket, edit: AiPurifyEdit): Boolean {
            if (ticket.edits.none { it.insertsNextToReplacement(edit) }) return false
            return ticketsByRow[edit.id].orEmpty().any { peer ->
                peer.sourceProof && peer.edits.singleOrNull()?.sameChange(edit) == true &&
                    decisions[peer.key]?.singleOrNull()?.action != "keep"
            }
        }
        val reviewedTickets = plan.tickets.flatMap { ticket ->
            val row = rows.getValue(ticket.rowId)
            val decision = decisions[ticket.key]?.singleOrNull()
            val confirmedTypos = hashSetOf<AiPurifyEdit>()
            val proposed = when (decision?.action) {
                "agree" -> ticket.edits
                "narrow" -> decision.rules.orEmpty().filterNotNull()
                    .flatMap { rule ->
                        val scoped = rule.copy(id = ticket.rowId)
                        val located = locate(row, scoped, keepCodedSpans = true, reviewScope = ticket.edits)
                        if (rule.type !in setOf("noise", "n", "夹码", "水印") || ticket.edits.none { it.type == "typo" }) {
                            located
                        } else {
                            // A category change cannot discard the same anchored correction.
                            fun priorTypo(edit: AiPurifyEdit) = ticket.edits.firstOrNull { it.type == "typo" && it.sameChange(edit) }
                            val candidates = located.ifEmpty {
                                locate(row, scoped.copy(type = "typo"), keepCodedSpans = true, reviewScope = ticket.edits)
                                    .takeIf { edits -> edits.all { priorTypo(it) != null } }.orEmpty()
                            }
                            candidates.map { edit -> priorTypo(edit)?.also { confirmedTypos.add(it) } ?: edit }
                        }
                    }
                    .filter { edit ->
                        withinTicket(row, edit, ticket) || adjustsSourceBackedInsertion(ticket, edit) ||
                            edit.type == "noise" && edit.new.isEmpty() &&
                            (ticketsByRow[ticket.rowId].orEmpty().any { peer ->
                                decisions[peer.key]?.singleOrNull()?.action in setOf("agree", "narrow") &&
                                    withinTicket(row, edit, peer)
                            } || noiseDrafts(row).any(edit::sameChange) ||
                                isRunFigure(edit) && noiseDrafts(row).count(::isRunFigure) >= 6 &&
                                draftsByRow[row.id].orEmpty().any { draft ->
                                    val old = draft.old.orEmpty()
                                    val start = row.input.indexOf(old)
                                    old.isNotEmpty() && start >= 0 && row.input.indexOf(old, start + 1) < 0 &&
                                        start <= edit.start && edit.end <= start + old.length
                                })
                    }
                else -> emptyList()
            }.filterNot(::losesAttestedTerm)
            if (decision?.action in setOf("keep", "narrow")) {
                val declined = (ticket.edits + listOfNotNull(ticket.tailAlternative))
                    .filterNot { edit -> proposed.any(edit::sameChange) }
                vetoed += declined
                if (decision?.action == "keep") kept += declined
            }
            if (ticket.sourceProof) {
                val proof = ticket.edits.single()
                sourceApproved += proposed.filter(proof::sameChange)
                emptyList()
            } else {
                val explicitTypo = decision?.action == "agree" && (ticket.draft.type == "typo" ||
                    ticket.draft.type.isNullOrBlank() && proposed.all { it.type == "typo" }) ||
                    decision?.action == "narrow" && decision.rules.orEmpty().any { it?.type == "typo" }
                val (reanchored, ordinary) = proposed.partition { adjustsSourceBackedInsertion(ticket, it) }
                sourceApproved += reanchored
                ordinary.map { ReviewedEdit(it, explicitTypo || it in confirmedTypos, ticketed = true) }
            }
        }
        val alreadyReviewed = plan.tickets.flatMap { it.edits }.groupBy { it.id }
        val checkedNumerals = reviewedTickets.map { it.edit }.filter(::isRunFigure).groupBy { it.id }
        fun contradictsNumeral(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
            val checked = checkedNumerals[row.id].orEmpty()
            return checked.isNotEmpty() && isRunFigure(edit) && dropsRetainedNumeral(row, edit, checked, noiseDrafts(row))
        }
        val additional = review.additional.orEmpty().filterNotNull().distinct().filter { it.id in plan.reviewIds }
            .flatMap { rule ->
                locate(rows.getValue(rule.id), rule, keepCodedSpans = true)
                    .filterNot(::losesAttestedTerm)
                    .map { ReviewedEdit(it, rule.type == "typo", ticketed = false) }
            }
        val codedRows = plan.sourceFacts.filter { it.type == "noise" && it.new.isEmpty() }.mapTo(hashSetOf()) { it.id }
        val checkedKeeps = kept.filter { it.id in codedRows && it.new.isEmpty() }.map { it.copy(type = "noise") }
        val provenDespiteConflict = (additional.map { it.edit } + checkedKeeps).distinct().filter { edit ->
            val row = rows.getValue(edit.id)
            kept.any(edit::sameChange) && !protected(row, edit) && independentlyVerifiedNoise(row, edit, inputs)
        }
        val supplemental = additional.filterNot { (edit, _) ->
            val row = rows.getValue(edit.id)
            alreadyReviewed[edit.id].orEmpty().any { it.overlaps(edit) && !edit.enclosesNoise(it) } &&
                !(duplicatedAction.find(row.input, edit.start)?.range?.first == edit.start &&
                    edit.new.isEmpty() && edit.old in listOf("放出", "发出")) ||
                plan.accepted.any { it.overlapsOrDuplicatesInsertion(edit) && !edit.enclosesNoise(it) } ||
                contradictsNumeral(row, edit)
        }
        val compatibleTickets = reviewedTickets.filterNot { contradictsNumeral(rows.getValue(it.edit.id), it.edit) }
        val positive = (compatibleTickets + supplemental).groupBy { it.edit.id }
        val approvedTails = reviewedQuoteTails(rows, positive.values.flatten().map { it.edit }) +
            reviewedTrailingWatermarks(rows, compatibleTickets.map { it.edit }, plan.sourceFacts)
        val supplementalPrefixes = supplemental.map { it.edit }.filter { edit ->
            markedNumeral.matches(edit.old) || pinyinNumber.matches(edit.old)
        }
        val reviewedPrefixes = (compatibleTickets.map { it.edit } + plan.accepted + plan.sourceFacts + supplementalPrefixes)
            .filter { it.start == 0 && it.old.length <= 4 && it.type == "noise" && it.new.isEmpty() }
            .mapTo(hashSetOf()) { it.id }
        val sourceFigures = plan.sourceFacts.filter(::isRunFigure).groupBy { it.id }
        val pendingWording = wordingChecks?.let { mutableListOf<AiPurifyWordingCheck>() }
        val resolved = positive.flatMap { (id, candidates) ->
            val row = rows.getValue(id)
            checkedReview(row, candidates, alreadyReviewed[id].orEmpty(), inputs, plan.supported + approvedTails,
                reviewedPrefixes, sourceFigures[id].orEmpty(), pendingWording) +
                reviewedSpacedWatermarks(row, draftsByRow[id].orEmpty(), candidates, kept)
        }
        val fallback = (plan.accepted + plan.supported).filterNot { edit ->
            vetoed.any(edit::sameChange) || deletesConfirmedClause(edit, sourceFigures[edit.id].orEmpty())
        }
        val approvedByRow = (resolved + fallback + plan.sourceFacts).filter(::isRunFigure).distinct().groupBy { it.id }
        val corroboratedRuns = inputs.flatMap { row ->
            val approvals = approvedByRow[row.id].orEmpty()
            if (approvals.size < 4) return@flatMap emptyList()
            val draft = draftsByRow[row.id].orEmpty().flatMap { rule ->
                locate(row, rule, keepCodedSpans = true, confirmedRun = true)
            }.filter(::isRunFigure).distinct()
            val codedTail = fallback.any { it.id == row.id && it.end == row.input.length &&
                it.type == "noise" && it.new.isEmpty() && isCodedSpan(it.old) }
            if (draft.size + (if (codedTail) 1 else 0) < 7 ||
                draft.count { edit -> approvals.any(edit::sameChange) } < 4
            ) {
                return@flatMap emptyList()
            }
            draft.filter { kept.none(it::overlaps) }
        }
        val fullSpans = plan.drafts.flatMap { draft ->
            val row = rows[draft.id] ?: return@flatMap emptyList()
            if (draft.old.orEmpty().length < 7 || draft.type == "typo") return@flatMap emptyList()
            locate(row, draft, keepCodedSpans = true).filter { edit ->
                edit.type == "noise" && edit.new.isEmpty() && isCodedSpan(edit.old) &&
                    (vetoed.none(edit::overlaps) || isGroupChatPayload(edit.old) &&
                        kept.none { it.overlaps(edit) && !belongsToSplitPinyin(edit, it) })
            }
        }
        val advertisingHeader = distributionHeader(inputs, rows)
        val completePromotions = plan.sourceFacts.filter { fact ->
            val row = rows.getValue(fact.id)
            fact in plan.labeledBookCodes || compactCodeWithPromotion.matches(fact.old) || verifiesEncodedPromotion(row, fact) ||
                dialoguePromotion(row)?.sameChange(fact) == true || scenePromotion(row)?.sameChange(fact) == true ||
                silentDialoguePromotion(row)?.sameChange(fact) == true ||
                exceptionClausePromotion(row)?.sameChange(fact) == true ||
                fact.type == "noise" && fact.old.length >= 8 && interruptedTimePromotion(row)?.sameChange(fact) == true ||
                interruptedTitleCode(row)?.sameChange(fact) == true ||
                inlineGroupBeforeProse(row)?.sameChange(fact) == true ||
                verifiedCodeInsideWord(row, inputs).any(fact::sameChange) ||
                fact.type == "noise" && fact.new.isEmpty() &&
                    (verifiedDistributorCode(fact.old) || verifiedNumericGroupPayload(fact.old)) ||
                distributorPromotions(row).any(fact::sameChange)
        }
        val confirmed = (resolved + sourceApproved + fullSpans + advertisingHeader + corroboratedRuns).filterNot { edit ->
            kept.any { it.sameChange(edit) || edit.enclosesNoise(it) && !belongsToSplitPinyin(edit, it) } ||
                completePromotions.any { fact -> edit.overlaps(fact) && !edit.sameChange(fact) } ||
                deletesConfirmedClause(edit, sourceFigures[edit.id].orEmpty())
        } + provenDespiteConflict.filterNot { edit -> completePromotions.any(edit::overlaps) }
        val sourceEvidence = plan.sourceFacts.filterNot { fact -> confirmed.any { edit -> edit.enclosesNoise(fact) } }
        val sourceEvidenceById = sourceEvidence.groupBy { it.id }
        val confirmedSourceCorrections = sourceApproved.filter { it in confirmed }.groupBy { it.id }
        val decided = (fallback + confirmed).filterNot { edit ->
            confirmedSourceCorrections[edit.id].orEmpty().any { edit.insertsNextToReplacement(it) ||
                edit.insertsSameTextAtBoundary(it) } ||
                deletesWordAcrossStampedCode(rows.getValue(edit.id), edit, sourceEvidenceById[edit.id].orEmpty()) ||
                sourceEvidence.any { fact ->
                    edit.overlaps(fact) || edit.insertsNextToReplacement(fact) || fact.insertsNextToReplacement(edit) ||
                        edit.insertsSameTextAtBoundary(fact) ||
                        edit.id == fact.id && edit.new.isEmpty() && fact.new.isEmpty() &&
                        edit.old == fact.old && edit.old.length == 1 &&
                        (edit.start == fact.end || fact.start == edit.end) ||
                        sameLocationSuffixRemoval(rows.getValue(edit.id), fact, edit) ||
                        AiPurifySourceEvidence.deletesEquivalentRepeatedWording(rows.getValue(edit.id), fact, edit)
                }
        }
        val complete = decided.filterNot { part -> confirmed.any { full -> full.enclosesNoise(part) } }
        val decidedByRow = nonOverlapping(sourceEvidence + complete).groupBy { it.id }
        val finishedEdits = inputs.flatMap { row ->
            val edits = decidedByRow[row.id].orEmpty()
            if (edits.isEmpty() && watermarkEvidence == null) return@flatMap emptyList()
            val guarded = edits.mapIndexed { index, edit ->
                val previousEnd = edits.getOrNull(index - 1)?.end ?: 0
                val nextStart = edits.getOrNull(index + 1)?.start ?: row.input.length
                keepProseAtPromotionEdges(row, edit, inputs, previousEnd, nextStart)
            }
                .filterNot { removesEstablishedText(row, it, inputs) }
            val consolidated = closeWatermarkGaps(row, guarded, draftsByRow[row.id].orEmpty(), kept)
            val restored = restoreWatermarkEdges(row, consolidated, inputs, kept)
            val clauseTails = confirmedScatteredClauseTails(row, restored)
            val recovered = watermarkEvidence?.recoverScatteredNumbers(row, restored) { edit ->
                val interruptsCount = row.input.getOrNull(edit.end) == '一' && foreignFigureInQuantity(row.input, edit) ||
                    interruptsMannerIdiom(row.input, edit) || interruptsIndefiniteCount(row.input, edit) ||
                    interruptsSpokenLocation(row.input, edit)
                !protected(row, edit, quantityIsParticle = interruptsCount) && !removesEstablishedText(row, edit, inputs)
            }.orEmpty()
            val admitted = restored + recovered + clauseTails.filterNot { edit -> recovered.any(edit::overlaps) }
            val scattered = watermarkEvidence?.let { edition ->
                fun canRemoveFigure(edit: AiPurifyEdit, quantityIsParticle: Boolean): Boolean =
                    admitted.any { existing ->
                        existing.new.isEmpty() && existing.start <= edit.start && existing.end >= edit.end
                    } || admitted.none(edit::overlaps) && !protected(row, edit, quantityIsParticle = quantityIsParticle) &&
                        !removesEstablishedText(row, edit, inputs)

                edition.confirmScatteredNumber(row, canRemoveQuantity = { edit -> canRemoveFigure(edit, true) }) { edit ->
                    canRemoveFigure(edit, interruptsMannerIdiom(row.input, edit) || interruptsIndefiniteCount(row.input, edit) ||
                        interruptsCasualChat(row.input, edit) || interruptsSpokenLocation(row.input, edit))
                }.ifEmpty {
                    edition.confirmPlainScatteredNumber(row) { edit ->
                        canRemoveFigure(edit, foreignFigureInQuantity(row.input, edit))
                    }
                }
            }.orEmpty()
            val withScattered = admitted + scattered.filterNot { edit -> admitted.any(edit::overlaps) }
            val allEdits = (withScattered + listOfNotNull(
                confirmedCodedArrowTail(row, withScattered),
                confirmedDialogueTail(row, withScattered),
                confirmedTerminalCodeMark(row, withScattered),
                confirmedAppearanceCode(row, withScattered),
            ))
                .mapNotNull { preserveDialogueColon(row, it) }
            val finished = allEdits.filterNot { edit ->
                losesAttestedTerm(edit) || repeatsTextAcrossRemovedCode(row.input, edit, allEdits) ||
                    deletesWordAcrossStampedCode(row, edit, sourceEvidenceById[row.id].orEmpty())
            }
            if (finished.isEmpty()) return@flatMap emptyList()
            val cleaned = apply(row.input, finished)
            if (cleaned == null || row.wholeParagraph && finished.none { it.type == "ad" } && cleaned.isBlank()) {
                emptyList()
            } else {
                val recoveredWording = wordingAcrossDeletedNoise(row, finished).filter { edit ->
                    kept.none(edit::overlaps) && !losesAttestedTerm(edit) &&
                        !protected(row, edit) && !removesEstablishedText(row, edit, inputs)
                }
                (finished + recoveredWording).sortedBy { it.start }
            }
        }
        if (wordingChecks != null && !pendingWording.isNullOrEmpty()) {
            val occupied = finishedEdits.groupBy { it.id }
            wordingChecks += pendingWording.distinct().filter { (edit, _) ->
                val row = rows.getValue(edit.id)
                kept.none(edit::overlaps) && occupied[edit.id].orEmpty().none { edit.overlapsOrDuplicatesInsertion(it) } &&
                    !removesEstablishedText(row, edit, inputs) && !losesAttestedTerm(edit) &&
                    apply(row.input, listOf(edit))?.isNotBlank() == true
            }
        }
        return finishedEdits
    }

    private fun wordingAcrossDeletedNoise(row: AiPurifyInput, edits: List<AiPurifyEdit>): List<AiPurifyEdit> {
        val cuts = edits.filter { edit ->
            edit.type == "noise" && edit.new.isEmpty() && edit.start > 0 && edit.end < row.input.length
        }.sortedBy { it.start }
        if (cuts.isEmpty()) return emptyList()
        val text = apply(row.input, cuts) ?: return emptyList()
        var removed = 0
        val joins = cuts.map { cut -> (cut.start - removed).also { removed += cut.old.length } }
        return AiPurifySourceEvidence.wordingAcrossDeletedNoise(row.copy(input = text), joins).mapNotNull { edit ->
            if (joins.any { it > edit.start && it < edit.end }) return@mapNotNull null
            val shift = cuts.indices.takeWhile { joins[it] <= edit.start }.sumOf { cuts[it].old.length }
            val restored = edit.copy(start = edit.start + shift)
            restored.takeIf {
                edits.none(it::overlaps) && row.input.regionMatches(it.start, it.old, 0, it.old.length)
            }
        }
    }

    fun mergeWordingChecks(
        inputs: List<AiPurifyInput>,
        edits: List<AiPurifyEdit>,
        checks: List<AiPurifyEdit>,
    ): List<AiPurifyEdit> {
        if (checks.isEmpty()) return edits
        val verified = edits.groupBy { it.id }
        val compared = nonOverlapping(checks).groupBy { it.id }
        return inputs.flatMap { row ->
            val certain = verified[row.id].orEmpty()
            val candidates = compared[row.id].orEmpty().filter { candidate -> certain.none(candidate::overlaps) }
            if (candidates.isEmpty()) return@flatMap certain
            val combined = certain + candidates
            if (apply(row.input, combined)?.isNotBlank() == true) combined.sortedBy { it.start } else certain
        }
    }

    private fun AiPurifyEdit.insertsNextToReplacement(replacement: AiPurifyEdit): Boolean =
        id == replacement.id && type == "typo" && replacement.type == "typo" &&
            replacement.old.length == 1 && replacement.new.length == 1 &&
            (end == replacement.start && new == old + replacement.new ||
                start == replacement.end && new == replacement.new + old)

    private fun AiPurifyEdit.insertsSameTextAtBoundary(other: AiPurifyEdit): Boolean {
        if (id != other.id || type != "typo" || other.type != "typo" ||
            new.length <= old.length || other.new.length <= other.old.length
        ) return false
        val (left, right) = if (start < other.start) this to other else other to this
        return left.end == right.start && left.new.startsWith(left.old) && right.new.endsWith(right.old) &&
            left.new.substring(left.old.length) == right.new.dropLast(right.old.length)
    }

    private fun AiPurifyEdit.overlapsOrDuplicatesInsertion(other: AiPurifyEdit): Boolean =
        overlaps(other) || insertsSameTextAtBoundary(other)

    private fun repeatsTextAcrossRemovedCode(text: String, insertion: AiPurifyEdit, edits: List<AiPurifyEdit>): Boolean {
        if (insertion.type != "typo" || insertion.new.length <= insertion.old.length) return false
        return edits.any { code ->
            code.type == "noise" && code.new.isEmpty() && (
                code.end == insertion.start && insertion.new.endsWith(insertion.old) &&
                    text.take(code.start).endsWith(insertion.new.dropLast(insertion.old.length)) ||
                code.start == insertion.end && insertion.new.startsWith(insertion.old) &&
                    text.startsWith(insertion.new.drop(insertion.old.length), code.end)
                )
        }
    }

    private fun reviewedSpacedWatermarks(
        row: AiPurifyInput,
        drafts: List<AiPurifyRuleCandidate>,
        checked: List<ReviewedEdit>,
        kept: List<AiPurifyEdit>,
    ): List<AiPurifyEdit> {
        val approved = checked.filter { it.ticketed }.map { it.edit }
            .filter { it.type == "noise" && it.new.isEmpty() }.distinct()
        if (approved.size < 3) return emptyList()
        val text = row.input
        return drafts.flatMap { draft ->
            val old = draft.old ?: return@flatMap emptyList()
            val new = draft.new ?: return@flatMap emptyList()
            if (draft.type != "noise" || !bracketedNumeral.containsMatchIn(old)) return@flatMap emptyList()
            val at = text.indexOf(old)
            if (at < 0 || text.indexOf(old, at + 1) >= 0) return@flatMap emptyList()
            deletedRanges(old, new).orEmpty().mapNotNull { range ->
                val span = old.substring(range)
                if (span.length !in 8..64 || !bracketedNumeral.containsMatchIn(span) ||
                    nonWhite.findAll(span).take(3).count() < 3 || !AiPurifySourceEvidence.numericHomophones(span) ||
                    ordinaryProseRun.containsMatchIn(span)
                ) return@mapNotNull null
                val edit = AiPurifyEdit(row.id, at + range.first, span, "", "noise")
                val pieces = approved.filter { it.start >= edit.start && it.end <= edit.end }
                if (pieces.size < 3 || kept.any(edit::overlaps) || protected(row, edit, mixed = true)) {
                    return@mapNotNull null
                }
                // Only whitespace between fully reviewed fragments can be absorbed by the joined deletion.
                val covered = (edit.start until edit.end).all { offset ->
                    text[offset].isWhitespace() || pieces.any { offset in it.start until it.end }
                }
                edit.takeIf { covered && (!row.wholeParagraph || span.length < text.length) &&
                    quoteDefect(text.removeRange(edit.start, edit.end)) <= quoteDefect(text) }
            }
        }
    }

    private fun closeWatermarkGaps(
        row: AiPurifyInput,
        edits: List<AiPurifyEdit>,
        drafts: List<AiPurifyRuleCandidate>,
        kept: List<AiPurifyEdit>,
    ): List<AiPurifyEdit> {
        val present = edits.sortedBy(AiPurifyEdit::start).toMutableList()
        val text = row.input
        for (draft in drafts) {
            val old = draft.old.orEmpty()
            if (draft.type !in setOf("noise", "ad") || old.length < 7) continue
            val start = text.indexOf(old)
            val new = draft.new ?: continue
            if (start < 0 || text.indexOf(old, start + 1) >= 0) continue
            for (range in deletedRanges(old, new).orEmpty()) {
                val left = start + range.first
                val right = start + range.last + 1
                val original = text.substring(left, right)
                val pieces = present.filter {
                    it.type == "noise" && it.new.isEmpty() && it.start >= left &&
                        (it.end <= right || it.start < right && it.end == text.length && text.length - right <= 2)
                }
                if (pieces.isEmpty()) continue
                if (!isCodedSpan(original) && !(pieces.size > 1 && original.count(AiPurifySourceEvidence::numericAlias) >= 4 &&
                        pieces.any { codedGroup.containsMatchIn(it.old) })
                ) continue
                val head = pieces.first()
                val tail = pieces.last()
                val shortTailPrefix = tail.end == text.length && encodedNumberTail.matches(text.substring(left, head.start))
                val safeLead = left == head.start || shortTailPrefix || left > 0 && right < text.length &&
                    isHan(text[left - 1]) && text[right] in "。！？!?." &&
                    text.substring(left, head.start) == " "
                val end = if (right + 1 < text.length && tail.end == right - 1 && text[right - 1] == ' ' &&
                    text[right] == '梦' && original.trimEnd().endsWith("ling", ignoreCase = true)
                ) right + 1 else right
                val safeTail = tail.end == right || end > right
                val gapsAreSpaces = pieces.zipWithNext().all { (a, b) ->
                    text.substring(a.end, b.start).all(Char::isWhitespace)
                }
                val from = if (safeLead) left else head.start
                val to = if (safeTail) end else tail.end
                val joined = AiPurifyEdit(row.id, from, text.substring(from, to), "", "noise")
                if (gapsAreSpaces && kept.none(joined::overlaps) &&
                    present.none { it.overlaps(joined) && it !in pieces } &&
                    quoteDefect(text.removeRange(from, to)) <= quoteDefect(text)
                ) {
                    present.removeAll(pieces.toSet())
                    present += joined
                    present.sortBy(AiPurifyEdit::start)
                }
            }
        }
        return closeCodedPromotionGaps(row, present, kept)
    }

    private fun closeCodedPromotionGaps(
        row: AiPurifyInput,
        edits: List<AiPurifyEdit>,
        kept: List<AiPurifyEdit>,
    ): List<AiPurifyEdit> {
        val text = row.input
        val joined = edits.zipWithNext().mapNotNull { (left, right) ->
            if (left.type != "noise" || right.type != "noise" || left.new.isNotEmpty() || right.new.isNotEmpty() ||
                right.start - left.end !in 1..3 || !right.old.trimStart('_', '＿', ' ').startsWith("代购") ||
                !isCodedSpan(right.old)
            ) return@mapNotNull null
            val gap = text.substring(left.end, right.start)
            val before = text.substring(0, left.start).takeLast(8)
            if (!gap.matches(Regex("""[折摺]…{1,2}""")) ||
                !before.contains(Regex("""刺[猬蝟]""")) ||
                left.old.any { !it.isDigit() && !mixedMark(it) }
            ) return@mapNotNull null
            val edit = left.copy(old = text.substring(left.start, right.end))
            edit.takeIf { kept.none(it::overlaps) && quoteDefect(text.removeRange(it.start, it.end)) <= quoteDefect(text) }
        }
        val attached = edits.mapNotNull { payload ->
            if (payload.type != "noise" || payload.new.isNotEmpty() || payload.old.count(::mixedMark) < 4 ||
                !AiPurifySourceEvidence.numericHomophones(payload.old)
            ) return@mapNotNull null
            val label = embeddedSearchLabel.matchAt(text, payload.end) ?: return@mapNotNull null
            val edit = payload.copy(old = payload.old + label.value)
            edit.takeIf { kept.none(it::overlaps) && !protected(row, it, mixed = true) &&
                quoteDefect(text.removeRange(it.start, it.end)) <= quoteDefect(text) }
        }
        val completed = joined + attached
        return if (completed.isEmpty()) edits else nonOverlapping(edits.filterNot { edit -> completed.any(edit::overlaps) } + completed)
    }

    private fun restoreWatermarkEdges(
        row: AiPurifyInput,
        edits: List<AiPurifyEdit>,
        inputs: List<AiPurifyInput>,
        kept: List<AiPurifyEdit>,
    ): List<AiPurifyEdit> = edits.map { edit ->
        if (!row.wholeParagraph || edit.new.isNotEmpty() || edit.old.length < 8) return@map edit
        val text = row.input
        val rightColon = text.getOrNull(edit.end)
        if (edit.type in setOf("ad", "noise") && rightColon in listOf(':', '：') &&
            text.getOrNull(edit.start - 1) == rightColon && text.getOrNull(edit.end + 1) in listOf('“', '「', '『') &&
            edit.old.any { it in "群羣峮裙" } && markedNumeral.findAll(edit.old).take(3).count() == 3 &&
            edit.old.count(::mixedMark) >= 3
        ) {
            val expanded = edit.copy(old = edit.old + rightColon)
            if (edits.none { it != edit && expanded.overlaps(it) } && kept.none(expanded::overlaps) &&
                !protected(row, expanded, mixed = true)
            ) return@map expanded
        }
        if (edit.type != "noise") return@map edit
        val trailingFigure = text.getOrNull(edit.end)
        if (trailingFigure in "贰貳叁肆伍陆陸柒捌玖".toList() && edit.old.last() in "」』】]" &&
            edit.old.any { it in "群羣峮" } && edit.old.count(::mixedMark) >= 4 &&
            text.take(edit.start).let { it.endsWith("行为") || it.endsWith("举动") } &&
            text.startsWith("指手画脚", edit.end + 1)
        ) {
            val expanded = edit.copy(old = edit.old + trailingFigure)
            if (edits.none { it != edit && expanded.overlaps(it) } && kept.none(expanded::overlaps) &&
                !protected(row, expanded, mixed = true)
            ) return@map expanded
        }
        if (text.getOrNull(edit.end) == '事' && markedNumeral.containsMatchIn(edit.old) &&
            heldObjectBeforeCode.containsMatchIn(text.take(edit.start)) &&
            heldObjectAfterCode.matchAt(text, edit.end + 1) != null && verifiedDistributorCode(edit.old + "事")
        ) {
            val expanded = edit.copy(old = edit.old + "事")
            if (edits.none { it != edit && expanded.overlaps(it) } && kept.none(expanded::overlaps) &&
                !protected(row, expanded, mixed = true)
            ) return@map expanded
        }
        if (edit.start >= 2 && text[edit.start - 1] == '〖' && text.indexOf('〗', edit.start) < 0 &&
            isHan(text[edit.start - 2]) && isHan(text.getOrNull(edit.end)) &&
            bracketedNumeral.containsMatchIn(edit.old) &&
            (isCodedSpan(edit.old) || AiPurifySourceEvidence.numericHomophones(edit.old))
        ) {
            val expanded = edit.copy(start = edit.start - 1, old = "〖" + edit.old)
            if (edits.none { it != edit && expanded.overlaps(it) } && kept.none(expanded::overlaps) &&
                !protected(row, expanded, mixed = true)
            ) return@map expanded
        }
        if (edit.old.count { mixedMark(it) || it in "〪〹〺" } < 3) return@map edit
        val placeTail = placeAfterWatermark.matchAt(text, edit.end)?.value
        if (placeTail != null && isCodedSpan(edit.old)) {
            val markedPrefix = text.take(edit.start).takeLast(3).takeLastWhile { !isHan(it) && mixedMark(it) }
            val codeStart = edit.start - markedPrefix.length
            val placeRestorations = (1..2).mapNotNull { count ->
                val start = codeStart - count
                if (start <= 0) return@mapNotNull null
                val aliases = text.substring(start, codeStart)
                if (aliases.none { it in "壹贰貳叁參肆伍陆陸柒捌玖" } || aliases.any {
                        !AiPurifySourceEvidence.numericAlias(it) && !AiPurifyBookWatermarks.isObfuscatedDigit(it)
                    }
                ) return@mapNotNull null
                val prefix = text.substring((start - 3).coerceAtLeast(0), start).takeLastWhile(::isHan)
                if ((1..prefix.length).none { length ->
                        val name = prefix.takeLast(length) + placeTail
                        inputs.any { other -> other.id != row.id && kotlin.math.abs(other.id - row.id) <= 3 && name in other.input }
                    }
                ) return@mapNotNull null
                val expanded = edit.copy(start = start, old = aliases + markedPrefix + edit.old)
                expanded.takeIf {
                    edits.none { it != edit && expanded.overlaps(it) } && kept.none(expanded::overlaps) &&
                        !protected(row, expanded, mixed = true) && !removesEstablishedText(row, expanded, inputs)
                }
            }
            placeRestorations.singleOrNull()?.let { return@map it }
        }
        val digits = text.take(edit.start).takeLastWhile { it in '0'..'9' || it in '０'..'９' }
        if (digits.length in 2..3 && digits.any { it in '0'..'9' } && digits.any { it in '０'..'９' } &&
            text.take(edit.start - digits.length).let { it.endsWith("请") || it.endsWith("有劳") || it.endsWith("劳烦") } &&
            politeRequestAfterCode.matchAt(text, edit.end) != null &&
            codedGroup.find(edit.old)?.let { marker -> edit.old.drop(marker.range.last + 1).all { it in ":：" } } == true
        ) {
            val restored = edit.copy(start = edit.start - digits.length, old = digits + edit.old)
            if (edits.none { it != edit && restored.overlaps(it) } && kept.none(restored::overlaps) &&
                !protected(row, restored, mixed = true)
            ) return@map restored
        }
        val candidates = listOf(edit.start - 1, edit.end).mapNotNull { offset ->
            val alias = text.getOrNull(offset) ?: return@mapNotNull null
            if (!AiPurifyBookWatermarks.isObfuscatedDigit(alias)) return@mapNotNull null
            val start = minOf(offset, edit.start)
            val end = maxOf(offset + 1, edit.end)
            val left = text.getOrNull(start - 1) ?: return@mapNotNull null
            val right = text.getOrNull(end) ?: return@mapNotNull null
            if (!isHan(left) || !isHan(right)) return@mapNotNull null
            val restored = edit.copy(start = start, old = text.substring(start, end))
            if (kept.any(restored::overlaps) || edits.any { it != edit && restored.overlaps(it) } ||
                protected(row, restored, mixed = true)
            ) return@mapNotNull null
            val word = "$left$right"
            val following = text.substring(end + 1)
            val knownPerson = following.take(2) in setOf("那边", "那里", "这边", "这里", "身上", "面前") &&
                inputs.count { it.id != row.id && word in it.input && kotlin.math.abs(it.id - row.id) <= 12 } >= 2 &&
                inputs.count { it.id != row.id && word in it.input } >= 3
            val interruptedChild = offset == edit.end && alias == '妻' && left == '孩' && right == '子' &&
                text.getOrNull(start - 2) in "男女".toList() && following.startsWith("太多")
            val interruptedSuffering = offset < edit.start && left == '这' && right == '个' &&
                text.getOrNull(start - 2) in "遭受吃".toList() && following.startsWith("罪") && isCodedSpan(edit.old)
            restored.takeIf { knownPerson || interruptedChild || interruptedSuffering }
        }
        candidates.singleOrNull() ?: edit
    }

    private fun confirmedScatteredClauseTails(row: AiPurifyInput, edits: List<AiPurifyEdit>): List<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptyList()
        val confirmed = edits.count { it.type == "noise" && it.old.length == 1 && it.new.isEmpty() }
        val codedTail = confirmed == 1 && edits.any {
            it.type == "noise" && it.end == row.input.length && it.old.length >= 8 && it.new.isEmpty() && isCodedSpan(it.old)
        }
        if (confirmed < 2 && !codedTail) return emptyList()
        val possible = (sequenceOf(
            interruptedPlaceClause, interruptedStateClause, interruptedSpeechClause, interruptedRequestClause,
            interruptedHonorific, interruptedTea, interruptedAfterTea, interruptedToday, strayLetterBeforeRepeatedCount,
            interruptedWatchTime,
        ) + interruptedReduplication.asSequence() + interruptedZeroClauses.asSequence()).flatMap { pattern ->
            pattern.findAll(row.input).map { pattern to it }
        }.mapNotNull { (pattern, match) ->
            val extra = match.groups[1]!!
            val char = extra.value.single()
            if (char !in "l〇" && !AiPurifySourceEvidence.numericAlias(char) && !AiPurifyBookWatermarks.isObfuscatedDigit(char)) {
                return@mapNotNull null
            }
            val edit = AiPurifyEdit(row.id, extra.range.first, extra.value, "", "noise")
            if (pattern == interruptedWatchTime && confirmed < 5) return@mapNotNull null
            val splitsTime = pattern == interruptedToday && confirmed >= 3 || pattern == interruptedWatchTime
            edit.takeIf { edits.none(it::overlaps) && !protected(row, it, quantityIsParticle = splitsTime) }
        }.distinct().toList()
        return possible.takeIf { confirmed >= 3 || it.size >= 2 }.orEmpty()
    }

    private fun interruptsIndefiniteCount(text: String, edit: AiPurifyEdit): Boolean =
        edit.old.singleOrNull() in "壹贰貳叁參肆伍陆陸柒捌玖".toList() &&
            indefiniteCount.containsMatchIn(text.take(edit.start)) &&
            text.getOrNull(edit.end) == '人' && text.getOrNull(edit.end + 1) in "都也还仍".toList()

    private fun interruptsCasualChat(text: String, edit: AiPurifyEdit): Boolean =
        edit.old.singleOrNull()?.isDigit() == true && text.take(edit.start).endsWith("随口聊") &&
            (text.startsWith("天，见", edit.end) || text.startsWith("天,见", edit.end))

    private fun interruptsSpokenLocation(text: String, edit: AiPurifyEdit): Boolean =
        edit.old.singleOrNull() in '０'..'９' && text.take(edit.start).takeLast(3) in setOf("说到这", "讲到这", "谈到这") &&
            (text.startsWith("里，", edit.end) || text.startsWith("里,", edit.end))

    private fun confirmedCodedArrowTail(row: AiPurifyInput, edits: List<AiPurifyEdit>): AiPurifyEdit? {
        if (!row.wholeParagraph || edits.count { isRunFigure(it) } < 5) return null
        val arrow = codedArrowTail.find(row.input.trimEnd()) ?: return null
        val start = arrow.range.first
        if (edits.any { start in it.start until it.end } || edits.none { isRunFigure(it) && it.end == start }) return null
        return AiPurifyEdit(row.id, start, arrow.value, "", "noise")
    }

    private fun confirmedDialogueTail(row: AiPurifyInput, edits: List<AiPurifyEdit>): AiPurifyEdit? {
        if (!row.wholeParagraph || row.after.orEmpty().trimStart().firstOrNull() !in listOf('“', '「', '『') ||
            edits.count(::isRunFigure) < 5
        ) return null
        val tail = markedDialogueTail.find(row.input.trimEnd()) ?: return null
        val start = tail.range.first
        val digit = edits.singleOrNull { it.end == start && isRunFigure(it) }
        val colon = (digit?.start ?: start) - 1
        if (row.input.getOrNull(colon) !in listOf('：', ':')) return null
        val speech = row.input.substring(0, colon).trimEnd { it.isDigit() || enclosed.matches(it.toString()) }
        if (!introducedSpeech.containsMatchIn(speech) && !voicedAttribution.containsMatchIn(speech)) return null
        val edit = AiPurifyEdit(row.id, start, tail.value, "", "noise")
        return edit.takeIf { edits.none(it::overlaps) && !protected(row, it) }
    }

    private fun confirmedTerminalCodeMark(row: AiPurifyInput, edits: List<AiPurifyEdit>): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val text = row.input.trimEnd()
        if (text.lastOrNull()?.lowercaseChar() in listOf('n', 'ｎ')) {
            val group = groupCodeAtEnd.find(text)?.groups?.get(1)
            if (group != null && isNumberedGroupFooter(group.value)) {
                val opening = group.range.first
                val removals = edits.filter { it.new.isEmpty() && it.start > opening }
                if ((opening + 1..group.range.last).all { index -> removals.any { index in it.start until it.end } }) {
                    val edit = AiPurifyEdit(row.id, opening, group.value.take(1), "", "noise")
                    return edit.takeIf { edits.none(it::overlaps) && !protected(row, it) }
                }
            }
        }
        val mark = text.lastIndex
        if (text.endsWith("■〕") && edits.count(::isRunFigure) >= 6 && edits.any {
                it.end == text.length - 2 && it.type == "noise" && it.new.isEmpty() && pinyinNumber.matches(it.old) &&
                    text.take(it.start).endsWith("——")
            }
        ) {
            val edit = AiPurifyEdit(row.id, text.length - 2, "■〕", "", "noise")
            return edit.takeIf { edits.none(it::overlaps) && !protected(row, it) }
        }
        if (text.lastOrNull() == '?' && edits.count(::isRunFigure) >= 3 && edits.any {
                it.end == mark && it.type == "noise" && it.new.isEmpty() && it.old.length >= 8 &&
                    pinyinNumber.find(it.old)?.range?.first == 0 && it.old.count(::mixedMark) >= 3 &&
                    text.getOrNull(it.start - 1) == '。'
            }
        ) {
            val edit = AiPurifyEdit(row.id, mark, "?", "", "noise")
            return edit.takeIf { edits.none(it::overlaps) && !protected(row, it) }
        }
        if (text.lastOrNull() != '⌒' || edits.count(::isRunFigure) < 3) return null
        if (edits.none {
                it.end == mark && it.type == "noise" && it.new.isEmpty() && pinyinNumber.matches(it.old) &&
                    row.input.getOrNull(it.start - 1) in listOf('？', '?', '！', '!')
            }
        ) return null
        val edit = AiPurifyEdit(row.id, mark, "⌒", "", "noise")
        return edit.takeIf { edits.none(it::overlaps) && !protected(row, it) }
    }

    private fun confirmedAppearanceCode(row: AiPurifyInput, edits: List<AiPurifyEdit>): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val text = row.input
        val removedCode = edits.singleOrNull { edit ->
            edit.start > 0 && edit.type in listOf("ad", "noise") && edit.new.isEmpty() && edit.old.length >= 12 &&
                edit.old.endsWith("搜索：") && edit.old.count(::mixedMark) >= 4 &&
                text.take(edit.start - 1).endsWith("身形一闪出") && text.startsWith("现在", edit.end) &&
                text.getOrNull(edit.start - 1)?.let(AiPurifySourceEvidence::numericAlias) == true
        } ?: return null
        val start = removedCode.start - 1
        val edit = AiPurifyEdit(row.id, start, text[start].toString(), "", "noise")
        return edit.takeIf { edits.none(it::overlaps) && !protected(row, it) }
    }

    private fun distributionHeader(
        inputs: List<AiPurifyInput>,
        rows: Map<Int, AiPurifyInput>,
    ): List<AiPurifyEdit> {
        fun declaresDistribution(text: String) = distributionLabel.matches(text.trim()) ||
            AiPurifyBookWatermarks.isRemarkedGroupDeclaration(text)
        val beginning = inputs.take(12).filter { it.id <= 12 && it.wholeParagraph }
        val distributors = beginning.filter { declaresDistribution(it.input) }
        if (distributors.size < 3) return emptyList()
        val first = distributors.first().id
        val last = distributors.last().id
        return (first..last).mapNotNull { id ->
            val row = rows[id] ?: return@mapNotNull null
            val text = row.input
            if (declaresDistribution(text) || spacedNumerals.matches(text) &&
                text.count { AiPurifySourceEvidence.numericAlias(it) || it.isDigit() } >= 5 ||
                text.length <= 24 && text.count(AiPurifySourceEvidence::numericAlias) >= 6 &&
                ("群" in text || "广告" in text)
            ) AiPurifyEdit(id, 0, text, "", "ad") else null
        }
    }

    private fun AiPurifyEdit.enclosesNoise(other: AiPurifyEdit) =
        id == other.id && type in setOf("noise", "ad") && new.isEmpty() && other.type == "noise" && other.new.isEmpty() &&
            start <= other.start && end >= other.end && old.length > other.old.length

    private fun deletesConfirmedClause(edit: AiPurifyEdit, figures: List<AiPurifyEdit>): Boolean {
        if (edit.type != "noise" || edit.new.isNotEmpty() || figures.size < 3) return false
        val comma = edit.old.indexOfFirst { it in "，," }
        if (comma < 0) return false
        val inside = figures.filter { edit.enclosesNoise(it) }
        if (inside.none { it.end <= edit.start + comma } ||
            inside.count { it.start > edit.start + comma } < 2
        ) return false
        // A distinct group-number match marks its individual digits inside the retained prose.
        val withoutFigures = apply(edit.old, inside.map { it.copy(start = it.start - edit.start) }) ?: return false
        return clauseAfterComma.containsMatchIn(withoutFigures)
    }

    private fun isRunFigure(edit: AiPurifyEdit): Boolean =
        edit.type == "noise" && edit.new.isEmpty() &&
            (watermarkNumeral.matches(edit.old) || edit.old.singleOrNull()?.let(AiPurifySourceEvidence::numericAlias) == true ||
                pinyinNumber.matches(edit.old))

    private fun overlapsWrittenProportion(text: String, start: Int, edit: AiPurifyEdit): Boolean {
        val end = start + edit.old.length
        return writtenProportion.findAll(text).any { match ->
            match.range.first < end && start <= match.range.last &&
                (match.range.first <= start || match.range.last + 1 >= end ||
                    edit.type != "noise" || edit.new.isNotEmpty() || !isCodedSpan(edit.old))
        }
    }

    private fun sameLocationSuffixRemoval(row: AiPurifyInput, fact: AiPurifyEdit, edit: AiPurifyEdit): Boolean {
        if (fact.id != edit.id || fact.new.isNotEmpty() || edit.new.isNotEmpty() ||
            (fact.old + edit.old) !in setOf("中里", "里中") ||
            (fact.end != edit.start && edit.end != fact.start)
        ) return false
        return row.input.getOrNull(minOf(fact.start, edit.start) - 1) in "怀屋室房袋兜袖箱洞".toList()
    }

    private fun deletesWordAcrossStampedCode(row: AiPurifyInput, edit: AiPurifyEdit, sourceFacts: List<AiPurifyEdit>): Boolean {
        if (edit.type != "noise" || edit.new.isNotEmpty() || !isHan(edit.old.singleOrNull())) return false
        return sourceFacts.any { code ->
            if (code.type != "noise" || code.new.isNotEmpty() || code.old.length < 8 ||
                edit.end != code.start && edit.start != code.end ||
                distributorCodeStamp.findAll(code.old).none { it.range.last == code.old.lastIndex }
            ) return@any false
            joinsWordAcrossPromotion(row.input, code.start, code.end)
        }
    }

    private fun joinsWordAcrossPromotion(text: String, start: Int, end: Int): Boolean =
        promotionSplitWords.any { word ->
            (1 until word.length).any { split ->
                start >= split && text.regionMatches(start - split, word, 0, split) &&
                    text.regionMatches(end, word, split, word.length - split)
            }
        }

    private fun completeGroupLinkDelimiters(
        row: AiPurifyInput,
        code: AiPurifyEdit,
        inputs: List<AiPurifyInput>,
    ): AiPurifyEdit {
        if (!row.wholeParagraph || code.type != "noise" && code.type != "ad" ||
            code.new.isNotEmpty() || code.old.length < 9 || !groupLinkEnding.containsMatchIn(code.old)
        ) return code
        val text = row.input
        val closing = when (text.getOrNull(code.start - 1)) {
            '{' -> '}'
            '[' -> ']'
            '｛' -> '｝'
            '［' -> '］'
            else -> return code
        }
        val start = code.start - 1
        val end = when {
            text.getOrNull(code.end) == closing -> code.end + 1
            text.getOrNull(code.end) in listOf(';', '；') &&
                text.getOrNull(code.end + 1) in listOf('[', '［', '{', '｛') -> code.end + 2
            else -> return code
        }
        val complete = code.copy(start = start, old = text.substring(start, end))
        return complete.takeIf {
            joinsAttestedWordAcrossCode(row, it, inputs) && !protected(row, it, mixed = true)
        } ?: code
    }

    private fun includeConfirmedLeadingGroupMark(
        row: AiPurifyInput,
        code: AiPurifyEdit,
        proposed: List<AiPurifyEdit>,
        inputs: List<AiPurifyInput>,
    ): AiPurifyEdit {
        if (!row.wholeParagraph || code.type != "noise" || code.new.isNotEmpty() ||
            code.old.length < 8 || row.input.getOrNull(code.start - 1) !in listOf('>', '＞') ||
            !disguisedDistributorStamp.containsMatchIn(code.old)
        ) return code
        val start = code.start - 1
        val complete = code.copy(start = start, old = row.input.substring(start, code.end))
        return complete.takeIf { expanded ->
            proposed.any(expanded::sameChange) && joinsAttestedWordAcrossCode(row, expanded, inputs) &&
                !protected(row, expanded, mixed = true)
        } ?: code
    }

    private fun joinsAttestedWordAcrossCode(
        row: AiPurifyInput,
        code: AiPurifyEdit,
        inputs: List<AiPurifyInput>,
    ): Boolean {
        val text = row.input
        val left = text.getOrNull(code.start - 1)?.takeIf(::isHan) ?: return false
        val right = text.getOrNull(code.end)?.takeIf(::isHan) ?: return false
        val word = "$left$right"
        return joinsWordAcrossPromotion(text, code.start, code.end) ||
            inputs.asSequence().filter { it.id != row.id && word in it.input }.take(2).count() == 2
    }

    private fun removesEstablishedText(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        fun touches(range: IntRange) = range.first < edit.end && edit.start <= range.last
        fun overlaps(match: MatchResult) = touches(match.range)
        val text = row.input
        val before = text.getOrNull(edit.start - 1)
        val after = text.getOrNull(edit.end)
        if (establishedHorsePhrase.findAll(text).any(::overlaps)) return true
        if (edit.type == "typo" && intentionalWording.findAll(text).any(::overlaps) ||
            AiPurifySourceEvidence.changesForecastDay(row, edit)
        ) return true
        if (edit.type == "typo" && (
                edit.old == "构" && edit.new == "烹" && before == '再' ||
                    predicativeSimilarity.findAll(text).any { touches(it.groups[1]!!.range) }
            )
        ) return true
        if (edit.type == "typo" && supernaturalPhotography.findAll(text).any { touches(it.groups[1]!!.range) }) {
            return true
        }
        if (edit.old == "猴" && edit.new.isEmpty() && joinedMonkeyReference.findAll(text).any(::overlaps)) return true
        if (edit.type == "typo" && edit.old in setOf("就", "便", "才") &&
            edit.new.startsWith(edit.old) && edit.new.length == 2 && edit.new.last() in "能可会" &&
            completeAcquisition.containsMatchIn(text.substring(edit.end))
        ) return true
        if (redactionMention.containsMatchIn(text) && namedRedaction.findAll(text).any(::overlaps)) return true
        if (edit.old == "在" && edit.new.isEmpty() &&
            explicitTimePreposition.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.old == "上" && edit.new.isEmpty() &&
            onlineShoppingPlatform.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.old == "问" && edit.new.isEmpty() &&
            intactSpokenQuestion.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.type == "typo") {
            if (after == '望' && (edit.old == "希" && edit.new == "绝" || edit.old == "绝" && edit.new == "希")) return true
            if ((edit.old == "他" && edit.new == "她" || edit.old == "她" && edit.new == "他") &&
                comparesHairLength.find(text)?.groups?.get(1)?.range?.let(::touches) == true
            ) return true
            if (before == '魔' && after == '士' &&
                (edit.old == "道" && edit.new == "导" || edit.old == "导" && edit.new == "道")
            ) return true
            if (edit.old == "逝" && edit.new == "事" &&
                euphemisticThreat.findAll(text).any { touches(it.groups[1]!!.range) }
            ) return true
            if (edit.new.isEmpty() && edit.old == "的" &&
                foodNounBeforeAttribution.findAll(text).any { touches(it.groups[1]!!.range) }
            ) return true
            if (edit.new.isEmpty() && rhymingClosingPronoun.find(text)?.groups?.get(1)?.range?.let(::touches) == true) {
                val clauses = text.split('，', ',')
                if (clauses.size >= 7 && clauses.dropLast(1).any { it.endsWith('我') }) return true
            }
            val prefix = edit.old.commonPrefixWith(edit.new).length
            val old = edit.old.substring(prefix)
            val new = edit.new.substring(prefix)
            val suffix = old.commonSuffixWith(new).length
            val original = old.dropLast(suffix)
            val replacement = new.dropLast(suffix)
            if (replacement in discussionTimeReferences &&
                continuedDiscussion.findAll(text).any { match ->
                    val topic = match.groups[1]!!
                    topic.range.first == edit.start + prefix && topic.value == original
                } && inputs.asSequence().filter { it.id != row.id && original in it.input }.take(2).count() == 2 &&
                inputs.any { it.id != row.id &&
                    ("去$original" in it.input || "关于$original" in it.input || "讨论$original" in it.input)
                }
            ) return true
            if (preservedWording[edit.old to edit.new]?.findAll(text)?.any { match ->
                    match.groups[1]?.range?.first == edit.start
                } == true || preservedWording[original to replacement]?.findAll(text)?.any { match ->
                    match.groups[1]?.range?.first == edit.start + prefix
                } == true
            ) return true
        }
        if (edit.type == "typo" && edit.old in relatives && edit.new in relatives &&
            inferredRelative.find(text)?.groups?.get(1)?.range?.first == edit.start &&
            laterClarification.containsMatchIn(row.after.orEmpty())
        ) return true
        if (edit.type == "typo" && (edit.old == "他" && edit.new == "她" || edit.old == "她" && edit.new == "他") &&
            hypotheticalSetting.find(text)?.groups?.get(1)?.range?.first == edit.start
        ) return true
        if (edit.old == "幅" && edit.new == "副" && before in listOf('这', '那') &&
            depictionOfExpression.containsMatchIn(text.substring(edit.end)) && inputs.any {
                it.id != row.id && kotlin.math.abs(it.id - row.id) <= 3 && "${before}幅模样" in it.input
            }
        ) return true
        if (edit.old == "定" && edit.new == "锭" && before == '铁' && text.startsWith("子", edit.end) &&
            inputs.any { it.id != row.id && kotlin.math.abs(it.id - row.id) <= 6 && "铁定子" in it.input }
        ) return true
        if (edit.old == "逼" && edit.new == "备" && before == '装') return true
        if (edit.old == "给" && edit.new == "拿" && text.startsWith("不出来", edit.end)) return true
        if (edit.old.length == 1 && edit.new.isEmpty() &&
            (titleInDialogueAction.findAll(text).any { it.groups[1]?.range?.first == edit.start } ||
                edit.old == "小" && affectionateNameAfterCount.findAll(text).any { it.groups[1]?.range?.first == edit.start })
        ) return true
        if (edit.type == "typo" && edit.old.length in 1..4 && edit.new in listOf("他", "她", "它") &&
            inputs.any { other ->
                kotlin.math.abs(other.id - row.id) <= 8 && markedCharacterName.findAll(other.input).any { mark ->
                    mark.groupValues[1] == edit.old
                }
            }
        ) return true
        if (edit.old == "群" && edit.new.isEmpty() &&
            collectivePeople.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.old == "湖" && text.startsWith("的笑话", edit.end) &&
            text.take(edit.start).endsWith("鱼汤") &&
            inputs.any { row.id - it.id in 1..3 && "鱼汤" in it.input } &&
            inputs.any { row.id - it.id in 1..3 && "湖水" in it.input }
        ) return true
        if (edit.old == "砸" && edit.new == "炸" && after == '完' &&
            inputs.any { it.id - row.id in 1..4 && "砸出来" in it.input }
        ) return true
        if ((edit.old == "他" && edit.new == "她" || edit.old == "她" && edit.new == "他") &&
            relativeClausePossessor.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.type == "typo" && edit.old.length == 1 && edit.new.length == 2) {
            if (edit.new[0] == edit.old[0] && edit.new[1] in "是有在把将" && edit.new[1] == after ||
                edit.new[1] == edit.old[0] && edit.new[0] in "是有在把将" && edit.new[0] == before
            ) return true
            if (edit.old == "了" && before in "拉推提摸敲拍按碰拽翻抖捏扯摇抬".toList() &&
                edit.new == "了" + before && isHan(after)
            ) return true
            if (edit.old == "怎" && edit.new == "怎么" && after == '样' ||
                edit.old == "样" && edit.new == "么样" && before == '怎'
            ) return true
            if (edit.old == "色" && edit.new == "色于" && text.take(edit.start).endsWith("不逊") ||
                edit.new == "于" + edit.old && text.take(edit.start).endsWith("不逊色")
            ) return true
            if (edit.old == "长" && edit.new in setOf("长高", "长大") && text.take(edit.start).endsWith("最近有") &&
                text.substring(edit.end).startsWith("，一些衣服")
            ) return true
            val insertion = when (edit.new) {
                edit.old + "都" -> edit.end
                "都" + edit.old -> edit.start
                else -> -1
            }
            if (insertion >= 0 && quantifiedNegation.findAll(text).any { it.range.last + 1 == insertion }) return true
        }
        if (edit.type == "typo" && edit.old == "那" && edit.new == "哪" &&
            text.take(edit.start).endsWith("又是") && text.startsWith("一款", edit.end) &&
            row.after.orEmpty().trimStart().trimStart('“', '「', '『').let {
                it.startsWith("对，") || it.startsWith("对,") || it.startsWith("没错")
            }
        ) return true
        if (edit.type == "typo" && edit.old == "忙" && edit.new.isEmpty() &&
            (text.startsWith("你帮不帮", edit.end) || text.startsWith("你能不能帮", edit.end))
        ) {
            val demonstrative = text.lastIndexOf('这', edit.start - 1)
            if (demonstrative >= 0) {
                val gap = text.substring(demonstrative + 1, edit.start)
                if (gap.isEmpty() || isCodedSpan(gap)) return true
            }
        }
        if (edit.new.isEmpty() && edit.old.any { it.isDigit() || it in hanNumerals } &&
            approximateDuration.findAll(text).any { match ->
                val range = match.groups[1]!!.range
                range.first < edit.end && edit.start <= range.last
            }
        ) return true
        if (edit.new.isEmpty() && edit.old in setOf("《", "》") &&
            pairedNameBrackets.findAll(text).any { edit.start == it.range.first || edit.start == it.range.last }
        ) return true
        if (edit.old == "嘤" && edit.new == "英" && before == '带') return true
        if (edit.old == "舔舐" && edit.new in setOf("舌头", "味蕾") && before == '让' &&
            text.startsWith("堕落", edit.end)
        ) return true
        if (edit.old == "不" && edit.new.isEmpty() && before != '不' && after != '不' && isHan(after) &&
            !AiPurifySourceEvidence.confirmsReviewedDeletion(row, edit)
        ) return true
        if (before == '师' && (edit.old == "傅" && edit.new == "父" || edit.old == "父" && edit.new == "傅")) {
            return true
        }
        if (edit.old == "又" && edit.new.isEmpty() &&
            repeatedAction.findAll(text).any { it.groups[2]?.range?.first == edit.start }
        ) return true
        if (edit.old == "真" && edit.new.isEmpty() &&
            emphaticDenial.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.old == "温" && edit.new == "暖" && text.startsWith("心体贴", edit.end) &&
            ("温水" in text || "温水" in row.before.orEmpty() || "温水" in row.after.orEmpty())
        ) return true
        if (edit.old == "子" && edit.new.isEmpty() && text.substring(0, edit.start).endsWith("一帮")) return true
        if (edit.old in setOf("大", "家", "子") && edit.new.isEmpty()) {
            val start = edit.start - "一大家子".indexOf(edit.old)
            if (start >= 0 && text.startsWith("一大家子", start)) return true
        }
        if (edit.old != edit.new && edit.old in setOf("吖", "呀", "啊") && edit.new in setOf("吖", "呀", "啊")) {
            return true
        }
        if (edit.old == "你" && edit.new == "您" || edit.old == "您" && edit.new == "你") return true
        if (before == '程' && (edit.old == "式" && edit.new == "序" || edit.old == "序" && edit.new == "式")) return true
        if (before == '床' && edit.old == "首" && edit.new == "头" ||
            before == '派' && edit.old == "式" && edit.new == "势"
        ) return true
        if (edit.old == "里" && edit.new.isEmpty() && edit.start >= 4 &&
            text.regionMatches(edit.start - 4, "不如橘子", 0, 4) && text.startsWith("健康", edit.end) &&
            "保卫局" in text
        ) return true
        if (edit.old == "与" && edit.new in setOf("但", "可", "而", "跟") &&
            withChildren.containsMatchIn(text.substring(edit.end))
        ) return true
        if (before == '想' && (edit.old == "像" && edit.new == "象" || edit.old == "象" && edit.new == "像")) return true
        if (before == '心' && edit.old == "理" && edit.new == "里" && text.startsWith("阴暗", edit.end)) return true
        if (edit.old == "桑" && edit.new.isEmpty() &&
            text.substring(0, edit.start).takeLast(2) in setOf("妹妹", "姐姐", "老师", "小姐", "前辈")
        ) return true
        if (edit.old == "送" && edit.new == "献" &&
            text.substring(0, edit.start).takeLast(2) in setOf("鲜血", "献血") &&
            text.substring(edit.end).startsWith("抽卡代币")
        ) return true
        if (edit.old.length == 1 && edit.new.length == 1 &&
            spokenCorrection.find(text.substring(edit.end))?.let { text.startsWith(edit.new, edit.end + it.value.length) } == true
        ) return true
        if (edit.old in setOf("擦", "嚓") && edit.new in setOf("擦", "嚓") &&
            quotedCrunch.findAll(text).any(::overlaps)
        ) return true
        if (edit.old == "味" && edit.new.isEmpty() &&
            explicitFlavor.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.old == "他" && edit.new == "它" && text.startsWith("给的", edit.end)) return true
        if (edit.old in setOf("她", "他") && edit.new == "它" &&
            text.substring(edit.end).startsWith("完全建造完")
        ) return true
        if ((edit.old == "州" && edit.new == "洲" || edit.old == "洲" && edit.new == "州") && edit.start >= 3) {
            val place = text.substring(edit.start - 3, edit.end)
            if (place.all(::isHan) && inputs.any { it.id != row.id && place in it.input }) return true
        }
        if (edit.old == "满" && edit.new == "置" && before == '布' && after in listOf('，', ',')) return true
        if (edit.old == "狐" && edit.new == "胡" && text.startsWith("言狗语", edit.end)) return true
        if (edit.type == "typo" && isHan(edit.old.singleOrNull()) && isHan(edit.new.singleOrNull()) &&
            hyphenatedNames.findAll(text).any(::overlaps)
        ) return true
        if (edit.old.singleOrNull()?.let { it in "啊吧吗呢" } == true &&
            edit.new.singleOrNull()?.let { it in "啊吧吗呢" } == true && after in listOf('？', '?', '！', '!')
        ) return true
        if (edit.old == "才" && edit.new.isEmpty() &&
            (before in listOf('刚', '方') && after == '才' || before == '才' &&
                text.getOrNull(edit.start - 2) in listOf('刚', '方'))
        ) return true
        if (edit.old == "师" && edit.new == "师姐" && after == '妹') return true
        if (edit.old == "意" && edit.new.isEmpty() && before == '假' && after == '的') return true
        if (edit.old == "蓝" && edit.new == "兰" && before == '西' && after == '花') return true
        if (edit.old == "或" && edit.new.isEmpty() && before == '、' &&
            accompaniedVerb.containsMatchIn(text.substring(edit.end))
        ) return true
        if (before == '有' && after in "“「『".toList() && edit.new.isEmpty() &&
            edit.old.singleOrNull()?.let(::isHan) == true &&
            inputs.asSequence().filter { it.id != row.id }.filter { neighbor ->
                referredPerson.findAll(neighbor.input).any { it.groupValues[1] == edit.old }
            }.take(2).count() == 2
        ) return true
        if (edit.old in setOf("身", "套", "件") && edit.new in setOf("身", "套", "件") &&
            before?.let { it in "几两一二三四五六七八九十" || it.isDigit() } == true &&
            clothing.containsMatchIn(text.substring(edit.end).take(9))
        ) return true
        if (edit.new.isEmpty() && edit.old in setOf("我", "你", "他", "她", "它") &&
            text.substring(0, edit.start).takeLast(2) in setOf("虽然", "尽管", "即使", "就算") &&
            after != edit.old[0]
        ) return true
        if (edit.new.isNotEmpty() && ("仙贝" in text || "斯巴拉西" in text) &&
            punOnCapturing.findAll(text).any(::overlaps)
        ) return true
        if (quantity.findAll(text).any { it.isEstablishedCount(text) && overlaps(it) }) return true
        if (edit.new.isEmpty() && edit.old.length == 1 && edit.old.single() in hanNumerals &&
            AiPurifySourceEvidence.startsInterruptedPersonCount(text, edit.start)
        ) return true
        if (numericNotation.findAll(text).filter(::overlaps).any { number ->
                edit.type != "noise" || edit.new.isNotEmpty() || !isCodedSpan(edit.old) ||
                    number.range.first <= edit.start || number.range.last + 1 >= edit.end
            } || yearLabel.find(text)?.let(::overlaps) == true
        ) return true
        if (overlapsWrittenProportion(text, edit.start, edit) || numericComparison.findAll(text).any(::overlaps) ||
            parenthesizedMeasurement.findAll(text).any(::overlaps) ||
            measuredPrecision.findAll(text).any { touches(it.groups[1]!!.range) } ||
            measuredValue.findAll(text).any { touches(it.groups[1]!!.range) } ||
            displayNotation.findAll(text).any(::overlaps) || scoreNotation.findAll(text).any(::overlaps) ||
            scoreQuestion.findAll(text).any(::overlaps) || writtenZeroCount.findAll(text).any(::overlaps) ||
            partyCount.findAll(text).any(::overlaps) ||
            numberedTitle.find(text)?.let(::overlaps) == true ||
            physicalQuantity.findAll(text).any(::overlaps) || countedAnimal.findAll(text).any(::overlaps) ||
            rotatedDigit.findAll(text).any(::overlaps) ||
            identifierDeclaration.findAll(text).any(::overlaps)
        ) return true
        val titleCode = interruptedTitleCode(row)
        if (titleCode != null && (edit.start < titleCode.start || edit.enclosesNoise(titleCode))) return true
        if (isPairedVerse(row, inputs) && (edit.new.length != edit.old.length ||
                edit.type == "typo" && !AiPurifySourceEvidence.confirmsReplacement(row, edit))
        ) return true
        if (soundCaption.find(text)?.groups?.get(1)?.let { touches(it.range) } == true ||
            namedExpression.findAll(text).any { touches(it.groups[1]!!.range) } ||
            previousTitle.findAll(text).any { touches(it.groups[1]!!.range) }
        ) return true
        if (edit.type == "typo" && edit.new.isNotEmpty() &&
            (storySpell.findAll(text).any { touches(it.groups[1]!!.range) } ||
                namedCreature.find(text)?.groups?.get(1)?.let { touches(it.range) } == true) &&
            !hasWordEvidence(row, edit, inputs)
        ) return true
        if (keepsNameMisheardInDialogue(row, edit, inputs)) return true
        if (edit.type == "typo" && deliberateQuotation.findAll(text).any { touches(it.groups[1]!!.range) }) return true
        if (edit.new.isEmpty() && dialogueParticle.findAll(text).any { touches(it.groups[1]!!.range) }) return true
        if (edit.new.isEmpty() && namedRecipient.findAll(text).any { match ->
                val name = match.groups[1]!!
                touches(name.range) && (
                    name.value.length == 2 && edit.old.length == 1 && name.value.all {
                        !AiPurifySourceEvidence.numericAlias(it) && !AiPurifyBookWatermarks.isObfuscatedDigit(it)
                    } || inputs.asSequence().filter { it.id != row.id && name.value in it.input }.take(3).count() == 3
                )
            }
        ) return true
        if (repeatedSound.findAll(text).any(::overlaps) || readableExpression.findAll(text).any(::overlaps)) return true
        if (edit.old in setOf("撒", "洒") && edit.new in setOf("撒", "洒") &&
            projectedLight.findAll(text).any { it.groups[1]?.range?.first == edit.start }
        ) return true
        if (edit.new == "浑" && text.startsWith("然恍然", edit.end)) return true
        if (edit.old == "片" && edit.new == "闪" &&
            text.substring(0, edit.start).takeLast(3) in setOf("金光一", "红光一", "白光一", "火光一", "霞光一", "灯光一")
        ) return true
        if (edit.old in setOf("皇叔", "黄书") && edit.new in setOf("皇叔", "黄书") && before == '小' &&
            ("创作" in text || "不能明说" in text)
        ) return true
        if (edit.new.isEmpty() && emoticonFaces.findAll(text).any(::overlaps)) return true
        if (edit.new.isEmpty() && edit.old.length == 1 && isHan(edit.old.single()) &&
            heardSpeaker.findAll(text).any { match ->
                val name = match.groups[1]!!
                edit.start in name.range && inputs.asSequence()
                    .filter { other -> other.id != row.id && name.value in other.input }.take(3).count() == 3
            }
        ) return true
        if (repeatedInvocation.findAll(text).any(::overlaps)) return true
        if (edit.old == "❤" && edit.new.isEmpty() && isHan(before) && isHan(after)) return true
        if (establishedNickname(row, edit, inputs) != null) return true
        if (edit.new.isNotEmpty()) {
            if (edit.old == "分" && edit.new == "疏" && before == '生') return true
            if (edit.old == "在" && edit.new == "到" && before?.let { it in "放搁摆挂" } == true) return true
            if (edit.old == "受" && edit.new == "收" && text.startsWith("到", edit.end) &&
                text.substring(edit.end + 1).takeWhile(::isHan).take(8).endsWith("通知书")
            ) return true
            if (edit.old == "著" && edit.new == "着" &&
                before?.let { it in "长挂穿披戴看靠坐躺趴站拿举带抱望贴盯捧扶扯扛摆摇垂拽踩推听" } == true
            ) return true
            if (edit.old == "似" && edit.new == "死" &&
                sequenceOf(row.before, row.input, row.after).filterNotNull().any(euphemisticDeathComparison::containsMatchIn)
            ) return true
            if (edit.old in listOf("他", "她") && edit.new in listOf("他", "她") &&
                row.after.orEmpty().trimStart().startsWith(edit.old) &&
                possessiveAfterGesture.findAll(text).any { it.groups[1]?.range?.first == edit.start }
            ) return true
            if (edit.old == "大肠" && text.startsWith("老人", edit.end) &&
                row.after.orEmpty().take(32).contains("卫生意识")
            ) return true
            if (edit.old == "面" && text.startsWith("黄肌瘦", edit.end)) return true
            if (edit.old == "赤" && edit.new == "吃" && playfulCompliment.findAll(text).any(::overlaps)) return true
            if (edit.old == "阴" && edit.new == "因" && after == '人' &&
                text.substring(0, edit.start).endsWith("修行")
            ) return true
            if (edit.old == "做" && edit.new == "坐" && before == '围' &&
                text.startsWith("一团", edit.end) &&
                inputs.any { it.id - row.id in 1..2 && peopleStanding.containsMatchIn(it.input) }
            ) return true
            if (edit.old.length == 1 && edit.old[0] in "黑白赤红橙黄绿青蓝紫灰金银" &&
                edit.new in setOf("龙", "鹿", "牛", "羊", "猫", "狼", "狐") &&
                text.getOrNull(edit.end)?.let { it in "角尾耳爪" } == true
            ) return true
            if (edit.old == "了" && edit.new == "呢" && text.getOrNull(edit.end) in listOf('？', '?') &&
                rhetoricalEnding.containsMatchIn(text.substring(0, edit.start))
            ) return true
            return changesEstablishedReference(row, edit, inputs)
        }
        if (edit.old in listOf(":", "：") && edit.end == text.length &&
            row.after.orEmpty().trimStart().firstOrNull() in listOf('“', '「', '『') &&
            introducedSpeech.containsMatchIn(text.take(edit.start))
        ) return true
        if (edit.old == "了" && particleWordBoundary.findAll(text).any(::overlaps) &&
            !AiPurifySourceEvidence.confirmsRepeatedAspect(row, edit, inputs)
        ) return true
        if (edit.type == "noise" && edit.old == "到" && text.getOrNull(edit.start - 1) in "闻看见听碰遇感察".toList() &&
            text.getOrNull(edit.end) != '到'
        ) return true
        if (edit.old == "下" && text.getOrNull(edit.end) == '了' &&
            text.substring(0, edit.start).takeLast(2) in setOf("商量", "考虑", "打听", "确认")
        ) return true
        if (quotedRepeat.find(text)?.let(::overlaps) == true) return true
        if (edit.old in setOf("♂", "♀") && ornamentedWord.findAll(text).any(::overlaps)) return true
        if (edit.old.length == 1 && edit.old.single() in "〖〗【】『』" &&
            quoteDefect(text.removeRange(edit.start, edit.end)) > quoteDefect(text)
        ) return true
        if (edit.type == "ad" && authorGroup.matches(text) &&
            inputs.any { kotlin.math.abs(it.id - row.id) <= 3 && authorNotice.containsMatchIn(it.input) }
        ) return true
        if (edit.old.length > 2) return false
        if (codedName.findAll(text).any { name ->
                overlaps(name) && (text.getOrNull(name.range.first - 1) == '《' &&
                    text.getOrNull(name.range.last + 1) == '》' ||
                    inputs.any { it.id != row.id && name.value in it.input })
            }
        ) return true
        return letterRole.findAll(text).any { label ->
            overlaps(label) && inputs.any { other ->
                other.id != row.id && letterRole.findAll(other.input).any { it.groupValues[1] == label.groupValues[1] }
            }
        }
    }

    private fun establishedNickname(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): String? {
        if (!row.wholeParagraph || edit.old.length != 1 || edit.new.length > 1 || !isHan(edit.old[0]) ||
            edit.old[0] in "的地得了着也就"
        ) return null
        for (start in (edit.start - 2).coerceAtLeast(0)..edit.start) {
            if (row.input[start] !in "小老阿" || start + 3 > row.input.length) continue
            val name = row.input.substring(start, start + 3)
            if (!name.all(::isHan)) continue
            val following = inputs.asSequence().filter { it.id != row.id }.mapNotNull { other ->
                val index = other.input.indexOf(name)
                if (index < 0) null else other.input.getOrNull(index + name.length) ?: '\n'
            }.toList()
            if (following.size >= 3 && following.toSet().size >= 2) return name
        }
        return null
    }

    private fun isPairedVerse(row: AiPurifyInput, inputs: List<AiPurifyInput>): Boolean {
        val line = verseLine.matchEntire(row.input) ?: return false
        val length = line.groupValues[1].length
        if (line.groupValues[2].length != length) return false
        val paired = inputs.any { other ->
            kotlin.math.abs(other.id - row.id) == 1 &&
                verseLine.matchEntire(other.input)?.groupValues?.let {
                    it[1].length == length && it[2].length == length
                } == true
        }
        return paired && (0..1).any { offset ->
            inputs.any { it.id == row.id - offset - 1 && it.input.trimEnd().endsWith("——") }
        }
    }

    private fun changesEstablishedReference(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (!row.wholeParagraph) return false
        if (edit.new.length == edit.old.length + 1 && edit.new.first() in "小老阿" && edit.new.drop(1) == edit.old &&
            edit.old.length in 1..3 && edit.old.all(::isHan)
        ) {
            val nameStart = row.input.substring(edit.start).takeWhile(::isHan).take(4)
            return (2..nameStart.length).any { length ->
                val bareName = Regex("(?<![小老阿])" + Regex.escape(nameStart.take(length)))
                inputs.asSequence().filter { it.id != row.id && bareName.containsMatchIn(it.input) }.take(3).count() == 3
            }
        }
        if (edit.old.length != 1 || edit.new.length != 1 || !isHan(edit.old[0]) || !isHan(edit.new[0])) return false
        if (edit.old in listOf("他", "她") && edit.new in listOf("他", "她") &&
            recognizedVisitor.find(row.input)?.groups?.get(1)?.range?.first == edit.start
        ) {
            val title = greetedVisitor.find(row.after.orEmpty().trimStart())?.groupValues?.get(1)
            if (title != null && (edit.old == "他") == (title == "小哥" || title == "先生")) return true
        }
        if (nameAtDialogueOpening.findAll(row.input).any { match ->
                val name = match.groups[1]!!
                if (edit.start !in name.range) return@any false
                val fullName = Regex("[$surnames]" + Regex.escape(name.value))
                inputs.asSequence().filter { other ->
                    other.id != row.id && kotlin.math.abs(other.id - row.id) <= 45 && fullName.containsMatchIn(other.input)
                }.take(2).count() == 2
            }
        ) return true
        return (referenceName.findAll(row.input) + namedScent.findAll(row.input)).any { match ->
            val name = match.groups[1]!!
            if (edit.start !in name.range) return@any false
            val offset = edit.start - name.range.first
            val alternate = name.value.replaceRange(offset, offset + 1, edit.new)
            val corroboration = inputs.any { other -> other.id != row.id && name.value in other.input }
            corroboration && inputs.none { alternate in it.input }
        }
    }

    private fun MatchResult.isEstablishedCount(text: String): Boolean {
        val prior = text.getOrNull(range.first - 1)
        if (prior !in "这那哪第每".toList()) return false
        // 这里 / 那里 are demonstratives when followed immediately by a pause.
        return prior !in "这那哪".toList() || !value.endsWith('里') ||
            text.getOrNull(range.last + 1)?.let { it in normalPunctuation } != true
    }

    private fun dropsRetainedNumeral(
        row: AiPurifyInput,
        edit: AiPurifyEdit,
        checked: List<AiPurifyEdit>,
        drafts: List<AiPurifyEdit>,
    ): Boolean {
        if (!isRunFigure(edit) || edit.old.singleOrNull() !in hanNumerals.toList() || drafts.any(edit::sameChange)) return false
        return checked.any { approved ->
            if (approved.old.length != 1 || (edit.end != approved.start && approved.end != edit.start) ||
                drafts.none(approved::sameChange)
            ) return@any false
            val left = row.input.getOrNull(minOf(edit.start, approved.start) - 1)
            val right = row.input.substring(maxOf(edit.end, approved.end))
            physicalQuantity.containsMatchIn(edit.old + right.take(2)) ||
                left in surnames.toList() && isHan(right.firstOrNull()) && right.firstOrNull() !in countingWords.toList()
        }
    }

    private fun keepProseAtPromotionEdges(
        row: AiPurifyInput,
        edit: AiPurifyEdit,
        inputs: List<AiPurifyInput>,
        previousEnd: Int,
        nextStart: Int,
    ): AiPurifyEdit {
        if (edit.type != "noise" || edit.new.isNotEmpty() || edit.old.length < 7) return edit
        val dash = row.input.firstOrNull()?.takeIf { it in "—─━" }
        if (row.wholeParagraph && dash != null && row.input.lastOrNull() == dash &&
            row.input.take(edit.start).all { it == dash } && row.input.drop(edit.end).all { it == dash }
        ) {
            val body = edit.old.trim(dash)
            if (body.isNotEmpty() && body != edit.old) {
                return edit.copy(start = edit.start + edit.old.indexOf(body), old = body)
            }
        }
        val tail = row.input.substring(edit.end)
        val transfer = transferLabelBeforeQuoteEnd.matchAt(row.input, edit.end)
        if (transfer != null && transfer.range.last < nextStart &&
            enclosed.findAll(edit.old).take(2).count() == 2 && isCodedSpan(edit.old)
        ) {
            val extended = edit.copy(old = edit.old + transfer.value)
            if (!protected(row, extended, mixed = true)) return extended
        }
        // A watermarked foreign word can start before the code and continue just after it.
        val first = edit.old.first()
        val last = edit.old.last()
        if (first == last && first in "—─━" && referringToMoney.containsMatchIn(tail) &&
            row.input.take(edit.start).let { it.endsWith('元') || it.endsWith("两银子") } &&
            isCodedSpan(edit.old.substring(1, edit.old.lastIndex))
        ) return edit.copy(start = edit.start + 1, old = edit.old.substring(1, edit.old.lastIndex))
        val withoutFirst = edit.copy(start = edit.start + 1, old = edit.old.drop(1))
        val withoutLast = edit.old.dropLast(1)
        if (last in "～~" && tail.firstOrNull() in listOf('”', '」', '』') &&
            withoutLast.last() in "：:" && isCodedSpan(withoutLast)
        ) return edit.copy(old = withoutLast)
        if (last in "—─━" && tail.isBlank() && row.input.getOrNull(edit.start - 1) == last &&
            sceneTime.matches(row.input.take(edit.start - 1)) && isCodedSpan(withoutLast)
        ) return edit.copy(old = withoutLast)
        if (first in "小轻淡远长厚软暖慢静浅" && first == row.input.getOrNull(edit.start - 1) &&
            tail.startsWith('的') && isHan(tail.getOrNull(1)) && withoutFirst.old.first() in "群峮羣裠帬囷" &&
            withoutFirst.old.count { mixedMark(it) || it in "〬|『「" } >= 4 &&
            AiPurifySourceEvidence.numericHomophones(withoutFirst.old)
        ) return withoutFirst
        if (last == '究' && row.input.getOrNull(edit.start - 1) == '研' &&
            tail.firstOrNull() in "吧了，。！？".toList() && isCodedSpan(withoutLast)
        ) return edit.copy(old = withoutLast)
        val leadingStamp = distributorStamp.findAll(row.input.take(edit.start)).lastOrNull()
        if (leadingStamp != null && leadingStamp.range.last + 1 == edit.start && leadingStamp.range.first >= previousEnd &&
            drawnHeart.containsMatchIn(row.input.take(leadingStamp.range.first)) &&
            tail.firstOrNull() in "。！？".toList() && isCodedSpan(edit.old) &&
            edit.old.count { AiPurifySourceEvidence.numericAlias(it) || it.isDigit() } >= 6
        ) {
            return edit.copy(start = leadingStamp.range.first, old = leadingStamp.value + edit.old)
        }
        if (last in "内外前后" && tail.firstOrNull() in "，,。！？".toList() &&
            doorwayBeforeWatermark.containsMatchIn(row.input.take(edit.start)) && isCodedSpan(withoutLast)
        ) return edit.copy(old = withoutLast)
        val precedingBracket = row.input.getOrNull(edit.start - 1)
        if (edit.start > previousEnd && precedingBracket in listOf('】', '〗') &&
            distributorCodeStamp.find(edit.old)?.range?.first == 0 && verifiedDistributorCode(edit.old)
        ) {
            val withBracket = edit.copy(start = edit.start - 1, old = precedingBracket.toString() + edit.old)
            if (!protected(row, withBracket, mixed = true) &&
                quoteDefect(row.input.removeRange(withBracket.start, withBracket.end)) <
                quoteDefect(row.input.removeRange(edit.start, edit.end))
            ) return withBracket
        }
        // A separator between the original clauses can sit immediately after the watermark.
        if (last in "，," && isHan(row.input.getOrNull(edit.start - 1)) && isHan(tail.firstOrNull()) &&
            (isCodedSpan(withoutLast) || withoutLast.lastOrNull()?.let { mixedMark(it) || it in "〽〹〻" } == true)
        ) {
            val prefix = row.input.take(edit.start).trimEnd()
            val interruptsWord = promotionSplitWords.any { word ->
                (1 until word.length).any { i -> prefix.endsWith(word.take(i)) && tail.startsWith(word.drop(i)) }
            }
            if (!interruptsWord) return edit.copy(old = withoutLast)
        }
        val trailingStamp = distributorStamp.find(tail)?.takeIf { it.range.first == 0 }
        if (trailingStamp != null && isCodedSpan(edit.old)) {
            val extended = edit.copy(old = edit.old + trailingStamp.value)
            if (extended.end <= nextStart && bridgeAcrossDistributorStamp(row, extended, inputs) &&
                !protected(row, extended, mixed = true) &&
                quoteDefect(row.input.removeRange(extended.start, extended.end)) <= quoteDefect(row.input)
            ) return extended
        }
        if (tail.firstOrNull()?.let { it in "梦夢" } == true && edit.end < nextStart) {
            val extended = edit.copy(old = edit.old + tail.first())
            val stamp = distributorStamp.find(extended.old)
            val afterStamp = row.input.substring(extended.end)
            val beforeContrast = stamp != null && stamp.range.last == extended.old.lastIndex &&
                isCodedSpan(extended.old.take(stamp.range.first)) &&
                (afterStamp.startsWith("少数则") || afterStamp.startsWith("其余则"))
            if ((verifiedDistributorCode(extended.old) || beforeContrast) && !protected(row, extended, mixed = true)) return extended
        }
        if (isHan(last) && isCodedSpan(withoutLast)) {
            val before = row.input.take(edit.start)
            val isolatedLetter = before.lastOrNull()?.let { it in 'a'..'z' } == true &&
                isHan(before.getOrNull(before.lastIndex - 1)) && disguisedGroupChat.find(withoutLast)?.range?.first == 0
            val prefix = before.dropLast(if (isolatedLetter) 1 else 0).trimEnd()
            val restoresWord = promotionSplitWords.any { word ->
                (1 until word.length).any { position ->
                    word[position] == last && prefix.endsWith(word.take(position)) &&
                        tail.startsWith(word.substring(position + 1))
                }
            }
            if (restoresWord) {
                val start = if (isolatedLetter && previousEnd < edit.start) edit.start - 1 else edit.start
                return edit.copy(start = start, old = row.input.substring(start, edit.end - 1))
            }
        }
        if (isHan(first) && isHan(tail.firstOrNull())) {
            val keptPrefix = promotionSplitWords.firstNotNullOfOrNull { word ->
                (1 until word.length).firstOrNull { length ->
                    edit.old.startsWith(word.take(length)) && tail.startsWith(word.substring(length)) &&
                        isCodedSpan(edit.old.drop(length))
                }
            }
            if (keptPrefix != null) return edit.copy(start = edit.start + keptPrefix, old = edit.old.drop(keptPrefix))
        }
        if (first == last && last in "一二三四五六七八九十两" && tail.firstOrNull() in countingWords.toList() &&
            edit.old.count(::mixedMark) >= 4 && isCodedSpan(edit.old.dropLast(1))
        ) return edit.copy(old = edit.old.dropLast(1))
        if (last in "！!？?" && isCodedSpan(edit.old.dropLast(1))) {
            val before = row.input.take(edit.start).takeLastWhile(::isHan)
            val after = tail.takeWhile(::isHan)
            if (after.length in 2..8 && before.endsWith(after) && tail.getOrNull(after.length) == last) {
                return edit.copy(old = edit.old.dropLast(1))
            }
        }
        if (isHan(first) && isHan(last) && row.input.getOrNull(edit.start - 1) in listOf('，', ',', '、') &&
            tail.firstOrNull() in listOf('，', ',', '、', '：', ':')
        ) {
            val name = "$first$last"
            val code = edit.old.substring(1, edit.old.lastIndex)
            if (isCodedSpan(code) && code.count(::mixedMark) >= 3 &&
                inputs.asSequence().filter { it.id != row.id && name in it.input }.take(2).count() == 2
            ) return withoutFirst.copy(old = code)
        }
        if (first in 'a'..'z' && !edit.old[1].isAsciiLetter() && tail.takeWhile { it.isAsciiLetter() }.length >= 3) {
            return withoutFirst
        }
        if (isHan(first) && isHan(tail.firstOrNull()) && isCodedSpan(withoutFirst.old) &&
            ((first + tail.first().toString()) in fixedWordBridges || joinedPhrase(row, withoutFirst, inputs) != null)
        ) return withoutFirst
        if (first == '过' && row.input.getOrNull(edit.start - 1) in "见看听说问通念提谈".toList() &&
            isHan(tail.firstOrNull()) && markedPromotionPayload(withoutFirst.old)
        ) return withoutFirst
        val marker = promotionLead.find(edit.old)?.takeIf { edit.old.count(::unusualMark) >= 4 }
            ?: encodedPromotion.find(edit.old)?.takeIf { match ->
                markedPromotionPayload(edit.old) &&
                    edit.old.take(match.range.first) in setOf("勿", "莫", "毋", "切勿", "切莫", "千万别")
            } ?: return edit
        val cut = marker.range.first
        if (cut !in 1..4 || !edit.old.take(cut).all(::isHan) || !isHan(row.input.getOrNull(edit.end))) return edit
        return edit.copy(start = edit.start + cut, old = edit.old.substring(cut))
    }

    private fun preserveDialogueColon(row: AiPurifyInput, edit: AiPurifyEdit): AiPurifyEdit? {
        if (!row.wholeParagraph || edit.type != "noise" || edit.new.isNotEmpty() ||
            row.after.orEmpty().trimStart().firstOrNull() !in listOf('“', '「', '『')
        ) return edit
        val colon = edit.old.indexOfFirst { it in ":：" }
        val offset = edit.start + colon
        if (colon < 0 || row.input.length - offset !in 5..30 ||
            !introducedSpeech.containsMatchIn(row.input.take(offset).dropLastWhile {
                it.isDigit() || enclosed.matches(it.toString())
            })
        ) return edit
        val tail = row.input.substring(offset + 1)
        val decoratedDigits = tail.none { isHan(it) || it.isAsciiLetter() } &&
            enclosed.findAll(tail).take(2).count() == 2 && tail.count(::mixedMark) >= 2
        if (!isCodedSpan(tail) && !decoratedDigits) return edit
        return edit.takeIf { it.old.length > 1 }?.copy(new = edit.old[colon].toString())
    }

    private fun bridgeAcrossDistributorStamp(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        val left = row.input.take(edit.start).takeLastWhile(::isHan).takeLast(3)
        val right = row.input.drop(edit.end).takeWhile(::isHan).take(3)
        return (1..left.length).any { prefix ->
            (1..right.length).any { suffix ->
                val word = left.takeLast(prefix) + right.take(suffix)
                word.length in 3..5 && inputs.asSequence()
                    .filter { it.id != row.id && word in it.input }.take(2).count() == 2
            }
        }
    }

    fun apply(source: String, edits: List<AiPurifyEdit>): String? {
        var cursor = 0
        return buildString {
            for (edit in edits.sortedBy { it.start }) {
                if (edit.start < cursor || edit.end > source.length ||
                    !source.startsWith(edit.old, edit.start)
                ) return null
                append(source, cursor, edit.start)
                append(edit.new)
                cursor = edit.end
            }
            append(source, cursor, source.length)
        }
    }

    private fun isHan(char: Char?) = char != null && han.matches(char.toString())

    private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

    private fun contextHasPrefix(row: AiPurifyInput): Boolean =
        listOfNotNull(row.before, row.after).any { text ->
            text.lineSequence().any { strayPrefix.containsMatchIn(it) }
        }

    private fun surroundedByPrefixMarks(row: AiPurifyInput): Boolean {
        val before = row.before.orEmpty().lineSequence().lastOrNull { it.isNotBlank() }
        val after = row.after.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }
        return before != null && after != null && before.first() != after.first() &&
            strayPrefix.containsMatchIn(before) && strayPrefix.containsMatchIn(after)
    }

    private fun hasPrefixStem(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (row.input.getOrNull(edit.end) in "“「".toList() &&
            row.before.orEmpty().trimEnd().lastOrNull() in ":：".toList()
        ) return true
        val stem = row.input.substring(edit.end).take(2)
        if (stem.length != 2 || !stem.all(::isHan)) return false
        val contexts = listOfNotNull(row.before, row.after) + inputs.asSequence()
            .filter { it.id != row.id }.map { it.input }.toList()
        return contexts.any { stem in it } && contexts.none { edit.old + stem in it }
    }

    private fun prefixEvidence(inputs: List<AiPurifyInput>, tickets: List<AiPurifyReviewTicket>): List<AiPurifyEdit> {
        val rows = inputs.associateBy { it.id }
        val eligible = tickets.flatMap { it.edits }.filter { edit ->
            val row = rows.getValue(edit.id)
            row.wholeParagraph && edit.start == 0 && edit.new.isEmpty() && edit.type == "noise" &&
                edit.old.length == 1
        }.groupBy { it.id }.values.mapNotNull { edits -> edits.distinct().singleOrNull() }.sortedBy { it.id }
        val accepted = mutableListOf<AiPurifyEdit>()
        val run = mutableListOf<AiPurifyEdit>()
        fun finishRun() {
            if (run.isEmpty()) return
            val markers = run.joinToString("") { it.old }
            val signature = sequentialPromotion.find(markers)
            if (signature != null && (run.size >= 5 || nearbyWatermarks(rows.getValue(run.first().id), inputs) >= 2)) {
                accepted.addAll(run.subList(signature.range.first, signature.range.last + 1))
            }
            val established = run.filter { hasPrefixStem(rows.getValue(it.id), it, inputs) }
            if (run.size >= 5 && run.map { it.old }.distinct().size >= 4 && run.count { edit ->
                    val row = rows.getValue(edit.id)
                    edit.old.none(::isHan) && watermarkNumeral.matches(edit.old) ||
                        row.input.getOrNull(edit.end) in "“「".toList() &&
                        row.before.orEmpty().trimEnd().lastOrNull() in ":：".toList()
                } >= 2 && established.size >= 3
            ) accepted.addAll(established)
            run.clear()
        }
        for (candidate in eligible) {
            if (run.lastOrNull()?.id?.plus(1) != candidate.id) finishRun()
            run += candidate
        }
        finishRun()
        return accepted
    }

    private fun numericRun(row: AiPurifyInput, edits: List<AiPurifyEdit>, inputs: List<AiPurifyInput>): List<AiPurifyEdit> {
        val deletions = edits.filter { it.type == "noise" && it.new.isEmpty() }
        val digits = deletions.filter { watermarkNumeral.matches(it.old) }
        val marked = digits.filter { markedNumeral.matches(it.old) }
        val types = digits.map { it.old.single() }.distinct()
        val formal = digits.filter { edit -> edit.old.singleOrNull()?.let { it in numericNoiseGlyphs } == true }
        val formalRun = formal.size >= 4 && formal.map { it.old }.distinct().size >= 3 &&
            row.input.substringAfterLast('”', "").count(::unusualMark) >= 2
        if (!row.wholeParagraph || !formalRun && (digits.size < 5 || marked.size < 2 ||
            (marked.count { enclosed.matches(it.old) } == 0 &&
                types.count { it in numericNoiseGlyphs } < 2 && marked.size < 5) ||
            digits.count { isHan(row.input.getOrNull(it.start - 1)) && isHan(row.input.getOrNull(it.end)) } < 3
        )) return emptyList()
        return deletions.filter { edit ->
            if (pinyinNumber.matches(edit.old) || markedNumeral.matches(edit.old) ||
                edit.old.singleOrNull()?.let { it in numericNoiseGlyphs && it !in "零〇" } == true
            ) return@filter true
            val digit = edit.old.singleOrNull()?.takeIf { it in hanNumerals } ?: return@filter false
            val suffix = row.input.substring(edit.start).takeWhile(::isHan).take(3)
            val before = row.input.getOrNull(edit.start - 1)
            val after = row.input.getOrNull(edit.end)
            before != '第' && (suffix.length != 3 || inputs.none { it.id != row.id && suffix in it.input }) &&
                (after in "，。！？,.;:：”」".toList() && before !in hanNumerals.toList() ||
                    after == null && before in sentenceEnd.toList() ||
                    digit in "零〇" && (formalRun || nearbyWatermarks(row, inputs) >= 2 ||
                        marked.count { enclosed.matches(it.old) } >= 5) ||
                    isHan(before) && isHan(after) && joinedPhrase(row, edit, inputs) != null)
        }
    }

    private fun nearbyWatermarks(row: AiPurifyInput, inputs: List<AiPurifyInput>): Int =
        inputs.count { neighbor ->
            neighbor.id != row.id && kotlin.math.abs(neighbor.id - row.id) <= 5 &&
                (strayPrefix.containsMatchIn(neighbor.input) || trailingWatermark.containsMatchIn(neighbor.input) ||
                    neighbor.input.count(::unusualMark) >= 2)
        }

    private fun boundaryRuns(inputs: List<AiPurifyInput>, edits: List<AiPurifyEdit>): List<AiPurifyEdit> {
        val rows = inputs.associateBy { it.id }
        val prefixes = mutableListOf<AiPurifyEdit>()
        val suffixes = mutableListOf<AiPurifyEdit>()
        for (edit in edits) {
            if (edit.type != "noise" || edit.new.isNotEmpty()) continue
            val row = rows.getValue(edit.id)
            if (!row.wholeParagraph) continue
            if (edit.start == 0 && edit.old.length == 1) prefixes += edit
            if (edit.end == row.input.length &&
                row.input.substring(0, edit.start).trimEnd().lastOrNull() in sentenceEnd.toList() &&
                (edit.old.singleOrNull()?.let { it !in interjections } == true || pinyinNumber.matches(edit.old))
            ) suffixes += edit
        }
        fun corroboratedGroup(candidates: List<AiPurifyEdit>, edit: AiPurifyEdit): Boolean {
            val nearby = candidates.filter { kotlin.math.abs(it.id - edit.id) <= 5 }
            return nearby.map { it.id }.distinct().size >= 4 && nearby.map { it.old }.distinct().size >= 3 &&
                nearby.count { markedNumeral.matches(it.old) || fullWidthLetter.matches(it.old) } >= 2
        }
        return prefixes.filter { edit ->
            val row = rows.getValue(edit.id)
            corroboratedGroup(prefixes, edit) &&
                (watermarkNumeral.matches(edit.old) || fullWidthLetter.matches(edit.old) ||
                    hasPrefixStem(row, edit, inputs))
        } + suffixes.filter { corroboratedGroup(suffixes, it) }
    }

    private fun sourceReviewChecks(
        inputs: List<AiPurifyInput>,
        wordingById: Map<Int, List<AiPurifyEdit>> = inputs.associate { row ->
            row.id to AiPurifySourceEvidence.wordingSuggestions(row)
        },
    ): List<AiPurifyEdit> {
        val tails = inputs.mapNotNull { row ->
            if (!row.wholeParagraph) return@mapNotNull null
            literalTail.find(row.input)?.let { match ->
                AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
                    .takeUnless { protected(row, it) }
            }
        }
        val wording = inputs.flatMap { row ->
            val corrections = typoNeighborhoods.findAll(row.input).mapNotNull { match ->
                val edit = AiPurifyEdit(row.id, match.range.first, match.value, fixedTypoWords.getValue(match.value), "typo")
                edit.takeIf { fixedWordEvidence(row, it, inputs) && !protected(row, it) }
            }
            val repeats = duplicatedAction.findAll(row.input).mapNotNull { match ->
                AiPurifyEdit(row.id, match.range.first, match.value, "", "typo").takeUnless { protected(row, it) }
            }
            (corrections + repeats).toList() + wordingById.getValue(row.id).filterNot { protected(row, it) }
        }
        return boundaryRuns(inputs, tails) + inputs.mapNotNull(::decoratedGroupBeforeContrast) + wording
    }

    private fun hasBoundaryEvidence(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        val text = row.input
        val before = text.substring(0, edit.start).trimEnd()
        val after = text.substring(edit.end).trimStart()
        val neighboringNoise = nearbyWatermarks(row, inputs) >= 2 || contextHasPrefix(row)
        if (after.isEmpty() && before.lastOrNull() in sentenceEnd.toList()) {
            if (ellipsisLine.matches(before) && edit.old.singleOrNull()?.let {
                    isHan(it) && it !in interjections
                } == true && inputs.any { it.id != row.id && it.input == before }
            ) return neighboringNoise
            if (pinyinNumber.matches(edit.old)) return row.wholeParagraph
            if (watermarkNumeral.matches(edit.old)) return row.wholeParagraph &&
                (neighboringNoise || edit.old.none(::isHan) || before.contains('。') && row.input.count(::unusualMark) > 0)
            if (row.wholeParagraph && edit.old.singleOrNull()?.let { isHan(it) && it !in interjections } == true &&
                nearbyWatermarks(row, inputs) >= 3
            ) return true
        }
        if (edit.start == 0 && watermarkNumeral.matches(edit.old) && ellipsisLine.matches(after) &&
            inputs.any { it.id != row.id && it.input == after }
        ) return true
        if (edit.start == 0 && after.firstOrNull() in "“「".toList() &&
            row.before.orEmpty().trimEnd().lastOrNull() in ":：".toList()
        ) return neighboringNoise && (watermarkNumeral.matches(edit.old) || edit.old.singleOrNull()?.isAsciiLetter() == true)
        if (edit.start == 0 && (enclosed.matches(edit.old) || edit.old.singleOrNull()?.isDigit() == true) &&
            !standaloneNumber.containsMatchIn(text) && looksEmbedded(row, edit)
        ) return neighboringNoise || enclosed.matches(edit.old) && row.before.isNullOrEmpty() && row.after.isNullOrEmpty() &&
            row.input.substring(edit.end).firstOrNull()?.let(::isHan) == true
        return false
    }

    private fun fixedWordEvidence(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        val left = row.input.substring(0, edit.start)
        val right = row.input.substring(edit.end)
        if (edit.old == "到" && edit.new == "道" &&
            speechAttribution.findAll(row.input).any { it.range.last == edit.start }
        ) return true
        if (edit.old == "吧" && edit.new == "罢" && edit.start == 1 &&
            spokenSequence.containsMatchIn(row.input)
        ) return true
        if (edit.old == "遭" && edit.new == "糟" && comparative.containsMatchIn(left) &&
            (right.isEmpty() || right.trimStart().firstOrNull() in "，。！？；,.!?;”」".toList())
        ) return true
        if (edit.old == "附" && edit.new == "服" && right.startsWith("用") &&
            right.take(7).contains('药') && inputs.any { "服用" in it.input }
        ) return true
        if (edit.old == "系" && edit.new == "些" && left.endsWith("某") &&
            right.startsWith("地方")
        ) return true
        if (edit.old == "有" && edit.new == "要" && left.endsWith('还') &&
            left.takeLast(22).contains('比') && moreAdjective.containsMatchIn(right)
        ) return true
        if (edit.old == "练习" && edit.new == "联系" && "通过" in left.takeLast(16) &&
            contactPerson.containsMatchIn(right)
        ) return true
        if (edit.old == "边" && edit.new == "便" && condition.containsMatchIn(left) &&
            conditionalResult.containsMatchIn(right)
        ) return true
        if (edit.old in setOf("他", "她", "它") && edit.new == edit.old + "踢到" &&
            (left.endsWith("一脚把") || left.endsWith("一脚将")) && kickDestination.containsMatchIn(right)
        ) return true
        return false
    }

    private fun hasWordEvidence(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (fixedWordEvidence(row, edit, inputs)) return true
        val left = row.input.substring(0, edit.start)
        val right = row.input.substring(edit.end)
        val named = countedNoun.find(left)
        if (named != null && edit.new.length == 1 && named.groups[1]?.let { stem ->
                stem.value + edit.new in left.substring(0, named.range.first).takeLast(40)
            } == true
        ) return true
        val contexts = sequenceOf(row.before, row.after).filterNotNull() +
            inputs.asSequence().filter { it.id != row.id }.map { it.input }
        val others = contexts.toList()
        val leftHan = left.takeLastWhile(::isHan)
        val rightHan = right.takeWhile(::isHan)
        // A separate occurrence must confirm the same construction, with enough unchanged context.
        return (0..3).any { before ->
            (0..3).any { after ->
                before <= leftHan.length && after <= rightHan.length && before + after >= 3 &&
                    others.any { leftHan.takeLast(before) + edit.new + rightHan.take(after) in it } &&
                    others.none { leftHan.takeLast(before) + edit.old + rightHan.take(after) in it }
            }
        }
    }

    private fun quoteDefect(text: String): Int = quotePairs.sumOf { (open, close) ->
        var depth = 0
        var unmatched = 0
        for (char in text) {
            if (char == open) depth++
            if (char == close) {
                if (depth == 0) unmatched++ else depth--
            }
        }
        depth + unmatched
    }

    private fun repairsRepeatedOpener(text: String, edit: AiPurifyEdit): Boolean {
        val char = edit.old.singleOrNull() ?: return false
        if (quotePairs.none { it.first == char }) return false
        val start = if (text.getOrNull(edit.start - 1) == char) edit.start - 1 else edit.start
        val prefix = text.substring(0, start).trimEnd()
        return text.getOrNull(start + 1) == char && (prefix.isEmpty() || prefix.last() in ":：") &&
            quoteDefect(text) == 1 && quoteDefect(text.removeRange(edit.start, edit.end)) == 0
    }

    private fun isMixedWatermark(row: AiPurifyInput, start: Int, end: Int, token: String): Boolean {
        if (token.length < 6 || token.none(::unusualMark) && token.none { it in "〸〮〢〛〻〼〙〉〈" } ||
            ordinaryProseRun.containsMatchIn(token) && !AiPurifySourceEvidence.numericHomophones(token)
        ) return false
        val marks = token.count(::mixedMark) + bracketedNumeral.findAll(token).count()
        if (marks < 3 || token.any { it in "“”「」『』" }) return false
        val before = row.input.substring(0, start)
        val after = row.input.substring(end)
        if (token.any { it in "。！？；" }) {
            return before.lastOrNull() in "“「".toList() && after.takeWhile(::isHan).length >= 3 &&
                marks >= 4 && token.count { it.isAsciiLetter() } >= 3
        }
        val separatedPrefix = start == 0 && after.startsWith('　') && after.trimStart().any(::isHan)
        return separatedPrefix || before.any(::isHan) && (after.any(::isHan) || after.firstOrNull() in "”」".toList())
    }

    private fun mixedMark(char: Char): Boolean =
        unusualMark(char) || char in "^%％<>±_=＊*〻〼〘〙〚〛〸〮’″\\〫〈〉∝々澪" ||
            char in '〡'..'〩' || char in numericNoiseGlyphs ||
            Character.getType(char) == Character.MATH_SYMBOL.toInt()

    private fun repairsLeadingQuotePollution(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        val before = row.input.getOrNull(edit.start - 1)
        val after = row.input.getOrNull(edit.end)
        return before in "“「".toList() && edit.old.any { it in "。！？；" } ||
            before in "。！？".toList() && after in "”」".toList() &&
                bracketedNumeral.containsMatchIn(edit.old) && enclosed.findAll(edit.old).take(2).count() == 2
    }

    private fun mixedWatermark(row: AiPurifyInput, edits: List<AiPurifyEdit>): List<AiPurifyEdit> =
        edits.filter { edit ->
            edit.type == "noise" && edit.new.isEmpty() && edit.old.count(::unusualMark) >= 3 &&
                isMixedWatermark(row, edit.start, edit.end, edit.old) &&
                (unusualMark(edit.old.first()) || edit.old.first().isAsciiLetter()) &&
                (unusualMark(edit.old.last()) || edit.old.last().isAsciiLetter())
        }

    private fun joinedPhrase(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): String? {
        val left = row.input.substring(0, edit.start).takeLastWhile(::isHan)
        val right = row.input.substring(edit.end).takeWhile(::isHan)
        if (left.isEmpty() || right.isEmpty()) return null
        val joined = left.takeLast(1) + right.take(1)
        if (joined in cohesiveWords) return joined
        return (3 downTo 1).firstNotNullOfOrNull { size ->
            val phrase = left.takeLast(size) + right.take(size)
            phrase.takeIf {
                it in row.input.substring(edit.end) ||
                    it.length >= 3 && inputs.any { other -> other.id != row.id && it in other.input }
            }
        }
    }

    private fun independentlyVerifiedNoise(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (!row.wholeParagraph || edit.type != "noise" || edit.new.isNotEmpty() || edit.old.length != 1) return false
        val before = row.input.substring(0, edit.start)
        val after = row.input.substring(edit.end)
        if (before.endsWith("一个") && pairedSpeech.containsMatchIn(after)) return true
        if (!AiPurifySourceEvidence.numericAlias(edit.old.single()) || before.lastOrNull() !in "豹狼狐鹿熊狮蛇龙".toList()) {
            return false
        }
        val name = before.takeLast(1) + after.take(2)
        return name.length == 3 && name.all(::isHan) && inputs.asSequence()
            .filter { it.id != row.id && kotlin.math.abs(it.id - row.id) <= 12 && name in it.input }
            .take(3).count() == 3
    }

    private fun checkedReview(
        row: AiPurifyInput,
        candidates: List<ReviewedEdit>,
        drafts: List<AiPurifyEdit>,
        inputs: List<AiPurifyInput>,
        supported: List<AiPurifyEdit>,
        reviewedPrefixes: Set<Int>,
        sourceFigures: List<AiPurifyEdit>,
        wordingChecks: MutableList<AiPurifyWordingCheck>?,
    ): List<AiPurifyEdit> {
        val edits = candidates.map { it.edit }.distinct()
        val newSourceFigures = sourceFigures.filterNot { fact -> edits.any(fact::sameChange) }
        val confirmed = edits + newSourceFigures
        val grouped = numericRun(row, confirmed, inputs)
        val reviewedFigures = confirmed.count {
            it.type == "noise" && it.new.isEmpty() &&
                (watermarkNumeral.matches(it.old) || it.old.all(AiPurifySourceEvidence::numericAlias))
        }
        val typedAsSpelling = edits.count { edit ->
            edit.type == "typo" && edit.new.isEmpty() &&
                edit.old.singleOrNull()?.let(AiPurifySourceEvidence::numericAlias) == true
        }
        return candidates.mapNotNull { (edit, explicitTypo, ticketed) ->
            if (preservesStatementOrColloquialOmission(row, edit) ||
                AiPurifySourceEvidence.preservesSentenceFinalEmphasis(row, edit) ||
                AiPurifySourceEvidence.preservesIdentityModifier(row, edit) ||
                AiPurifySourceEvidence.preservesFallingAction(row, edit)
            ) return@mapNotNull null
            if (AiPurifySourceEvidence.confirmsReviewedDeletion(row, edit) || confirmedNarrativeCodePrefix(row, edit) ||
                edit.type == "typo" && AiPurifySourceEvidence.confirmsReplacement(row, edit)
            ) return@mapNotNull edit
            if (ticketed && explicitTypo) {
                completeReviewedAction(row, edit)?.let { return@mapNotNull it }
                if (repairsRepeatedAction(row, edit) || restoresMissingPredicate(row, edit)) return@mapNotNull edit
            }
            if (reviewedNumeralGap(row, edit) || ticketed && reviewedStrayLetter(row, edit, inputs) ||
                reviewedSentenceBoundary(row, edit) || reviewedSpeakerPrefix(row, edit, reviewedPrefixes)
            ) {
                return@mapNotNull edit.copy(type = "noise")
            }
            if (ticketed && typedAsSpelling >= 2 && typedAsSpelling + newSourceFigures.size >= 4 &&
                edit.type == "typo" && edit.new.isEmpty()
            ) {
                reviewedTypoWatermark(row, edit)?.let { return@mapNotNull it }
            }
            if (direct(row, edit) || supported.any(edit::sameChange) || grouped.any(edit::sameChange) ||
                corroborated(row, edit, drafts, inputs) ||
                reviewConfirmsNoise(row, edit, inputs, reviewedFigures, reviewedPrefixes, ticketed)
            ) return@mapNotNull edit

            val wasPermitted = corroboratesInsertion(edit, drafts) || explicitTypo && minimalReviewedTypo(row, edit, ticketed)
            val mislabeledSpelling = !explicitTypo && edit.old.singleOrNull()?.let(::isHan) == true &&
                edit.new.singleOrNull()?.let(::isHan) == true && minimalReviewedTypo(row, edit, ticketed)
            if (wordingChecks != null && isWordingCheck(edit) && (wasPermitted || explicitTypo || mislabeledSpelling)) {
                val checkStructure = ticketed && explicitTypo && edit.old.length != edit.new.length &&
                    edit.new.isNotEmpty() && (edit.old + edit.new).all(::isHan) &&
                    drafts.any { draft -> draft.type == "typo" && draft.overlaps(edit) }
                if ((wasPermitted || checkStructure || isWholeWordReplacement(edit) || mislabeledSpelling) &&
                    !keepsColloquialWording(row, edit)
                ) {
                    wordingChecks += AiPurifyWordingCheck(
                        edit, requiresHomophone = mislabeledSpelling || !wasPermitted && !checkStructure,
                    )
                }
                null
            } else {
                edit.takeIf { wasPermitted }
            }
        }.distinct()
    }

    private fun isWordingCheck(edit: AiPurifyEdit): Boolean =
        edit.type == "typo" && edit.old.length <= 3 && edit.new.length <= 3 &&
            edit.old.filterNot(::isHan) == edit.new.filterNot(::isHan) &&
            (edit.old + edit.new).any(::isHan)

    private fun isWholeWordReplacement(edit: AiPurifyEdit): Boolean =
        edit.type == "typo" && edit.old.length == 2 && edit.new.length == 2 &&
            (edit.old + edit.new).all(::isHan) && edit.old.none { it in edit.new }

    private fun preservesStatementOrColloquialOmission(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.type != "typo") return false
        if (edit.old == "忒" && edit.new == "特" && colloquialDegree.matchAt(row.input, edit.start) != null) return true
        val previous = row.input.getOrNull(edit.start - 1)
        if (edit.old == "来" && edit.new == "了" && previous == '出' && isHan(row.input.getOrNull(edit.end))) {
            return true
        }
        if (edit.old == "定" && edit.new == "别" && previous == '特' &&
            (row.input.startsWith("纪念版", edit.end) || row.input.startsWith("版本", edit.end))
        ) return true
        if ((edit.old == "厌" || edit.old == "厭") && edit.new.isEmpty() &&
            previous == '乞' && row.input.startsWith("人憎", edit.end)
        ) return true
        val schoolNameEnd = when {
            edit.old == "一门" && edit.new == "一定" -> edit.start
            edit.old == "门" && edit.new == "定" && row.input.getOrNull(edit.start - 1) == '一' -> edit.start - 1
            else -> null
        }
        if (schoolNameEnd != null && comparedSchool.containsMatchIn(row.input.take(schoolNameEnd)) &&
            schoolComparisonOutcome.containsMatchIn(row.input.drop(edit.end))
        ) return true
        if (edit.old == "茗" && edit.new in setOf("抿", "饮", "啜", "喝", "品") &&
            row.input.getOrNull(edit.end) == '着' && drinkingTea.containsMatchIn(row.input.take(edit.start))
        ) return true
        if ((edit.old == "只" || edit.old == "就") && edit.new == edit.old + "穿") {
            return habitBeforeOutfit.containsMatchIn(row.input.take(edit.end)) &&
                outfitAtClauseEnd.containsMatchIn(row.input.drop(edit.end))
        }
        if (edit.old == "是" && edit.new.length == 2 && edit.new[0] == '是' && edit.new[1] in "和跟与") {
            return jointFriendship.containsMatchIn(row.input.drop(edit.end))
        }
        val time = when {
            edit.old == "了" && edit.new == "吧" -> completedActionTime
            edit.old == "吧" && edit.new == "了" -> proposedActionTime
            else -> return false
        }
        val next = row.input.getOrNull(edit.end)
        return (next == null || next in "，,。！？；;”」』.!?") && time.containsMatchIn(row.input.take(edit.start))
    }

    private fun keepsColloquialWording(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        val before = row.input.take(edit.start).takeLast(40)
        val after = row.input.drop(edit.end)
        if (edit.old == "来" && isHan(after.firstOrNull()) && (
                edit.new.isEmpty() && before.lastOrNull() in "出起进回上过开下".toList() ||
                    edit.new == "了" && before.endsWith('起')
            )
        ) return true
        if (edit.new.isEmpty() && edit.old.length == 2) {
            if (before.endsWith('，') && edit.old in before.dropLast(1)) return true
            val followingPair = after.take(2)
            if (edit.old[0] == edit.old[1] && followingPair.length == 2 && followingPair[0] == followingPair[1] &&
                isHan(followingPair[0]) && followingPair[0] != edit.old[0]
            ) return true
        }
        if (edit.old == "的" && edit.new.isEmpty() && (
                before.contains("的名字是") && after.firstOrNull() in "，。？！,.”".toList() ||
                    nominalizedPlace.containsMatchIn(before) && after.startsWith("买")) ||
            edit.old == "临" && edit.new == "邻" && before.endsWith('相') ||
            edit.old == "敢" && edit.new == "敢用" && (after.startsWith("这个") || after.startsWith("这种"))
        ) return true
        if (edit.new.isEmpty() && edit.old.singleOrNull() in "尽仍就还便却总也才全都只已竟".toList() &&
            isHan(after.firstOrNull()) && edit.old.lastOrNull() != before.lastOrNull() && !before.endsWith('了')
        ) return true
        if (edit.old.singleOrNull() in "，,；;".toList() &&
            edit.new == edit.old + edit.new.lastOrNull() && edit.new.lastOrNull() in "但而却".toList()
        ) return true
        if (edit.new.length == edit.old.length + 1 && edit.new.startsWith(edit.old) &&
            before.endsWith("身上的") && after.firstOrNull() in "，,。？！".toList()
        ) return true
        return false
    }

    private fun reviewedTypoWatermark(row: AiPurifyInput, edit: AiPurifyEdit): AiPurifyEdit? {
        val before = row.input.getOrNull(edit.start - 1)
        val after = row.input.substring(edit.end)
        if (row.wholeParagraph && edit.old in setOf("_", "＿") && isHan(before) && isHan(after.firstOrNull()) &&
            row.input.count { it in "_＿" } == 1 && !protected(row, edit)
        ) return edit.copy(type = "noise")
        if (edit.old.length == 1 && edit.old.first().isAsciiLetter() && before in listOf('，', ',') &&
            after.startsWith("一个")
        ) return edit.copy(type = "noise")
        if (edit.old.length == 2 && edit.old.last() in "，," &&
            AiPurifySourceEvidence.numericAlias(edit.old.first()) && before in listOf('里', '内', '中') &&
            isHan(after.firstOrNull())
        ) return edit.copy(old = edit.old.take(1), type = "noise")
        return null
    }

    private fun reviewedQuoteTails(rows: Map<Int, AiPurifyInput>, edits: List<AiPurifyEdit>): List<AiPurifyEdit> {
        val tails = edits.distinct().filter { edit ->
            val row = rows.getValue(edit.id)
            val marker = edit.old.singleOrNull()
            row.wholeParagraph && edit.type == "noise" && edit.new.isEmpty() &&
                (pinyinNumber.matches(edit.old) || marker != null && marker !in interjections &&
                    (isHan(marker) || markedNumeral.matches(edit.old))) &&
                edit.end == row.input.length && row.input.getOrNull(edit.start - 1) in listOf('”', '」', '』') &&
                quoteDefect(row.input.take(edit.start)) == 0
        }.associateBy { it.id }
        return tails.values.filter { tail ->
            (-2..0).any { delta ->
                val cluster = (tail.id + delta..tail.id + delta + 2).mapNotNull(tails::get)
                cluster.map { it.old }.toSet().size == 3 && cluster.any { edit ->
                    markedNumeral.matches(edit.old) || edit.old.singleOrNull()?.let { marker ->
                        Character.UnicodeBlock.of(marker) == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                    } == true
                }
            }
        }
    }

    private fun reviewedTrailingWatermarks(
        rows: Map<Int, AiPurifyInput>,
        approved: List<AiPurifyEdit>,
        sourceFacts: List<AiPurifyEdit>,
    ): List<AiPurifyEdit> {
        fun isSuffix(edit: AiPurifyEdit): Boolean {
            val row = rows.getValue(edit.id)
            return row.wholeParagraph && edit.type == "noise" && edit.new.isEmpty() &&
                edit.end == row.input.length && literalTail.find(row.input)?.range?.first == edit.start
        }
        val knownTails = sourceFacts.filter(::isSuffix).associateBy { it.id }
        return approved.filter { edit ->
            val char = edit.old.singleOrNull() ?: return@filter false
            if (!isHan(char) || char in interjections || !isSuffix(edit)) return@filter false
            val nearby = (-4..4).mapNotNull { knownTails[edit.id + it] }
            nearby.any { edit.id - it.id in 1..2 } && nearby.any { it.id - edit.id in 1..2 } &&
                nearby.size >= 4 && nearby.count { markedNumeral.matches(it.old) } >= 2
        }
    }

    private fun reviewedNumeralGap(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (!row.wholeParagraph || edit.new.isNotEmpty() || edit.old.singleOrNull() !in hanNumerals.toList()) return false
        val before = row.input.getOrNull(edit.start - 1)
        val after = row.input.substring(edit.end)
        return before == '两' && edit.old != "两" && after.firstOrNull() in countingWords.toList() ||
            before in "都也却才".toList() && (after.startsWith("只敢") || after.startsWith("只能")) ||
            isHan(before) && coordinatedSubject.containsMatchIn(after) && row.input.count(::mixedMark) >= 3
    }

    private fun reviewedSingleAction(row: AiPurifyInput, edit: AiPurifyEdit): Boolean =
        row.wholeParagraph && edit.old in setOf("伊", "壹", "①") && edit.new == "一" &&
            row.input.getOrNull(edit.start - 1) in "嘴口手脚指袖头".toList() &&
            row.input.getOrNull(edit.end) in "吹挥甩抖拍点转晃按踢踩敲".toList()

    private fun reviewedStrayLetter(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        val letter = edit.old.singleOrNull() ?: return false
        if (!row.wholeParagraph || edit.new.isNotEmpty() || letter !in 'a'..'z') return false
        val before = row.input.substring(0, edit.start)
        val after = row.input.substring(edit.end)
        if (letter == 'l' && before.lastOrNull() in listOf('，', ',') && repeatedQuantity.containsMatchIn(after)) {
            return before.none { it.isAsciiLetter() } || nearbyWatermarks(row, inputs) > 0
        }
        return after.firstOrNull() in "。！？”」".toList() &&
            before.lastOrNull()?.let { isHan(it) && it !in "型款版组号素级档" } == true &&
            before.none { it.isAsciiLetter() } && nearbyWatermarks(row, inputs) > 0
    }

    private fun confirmedNarrativeCodePrefix(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (!row.wholeParagraph || edit.type != "noise" || edit.start != 0 || edit.new.isNotEmpty() ||
            !watermarkNumeral.matches(edit.old) || !narrativeCodePrefix.containsMatchIn(row.input.substring(edit.end))
        ) return false
        return sequenceOf(row.before, row.after).filterNotNull().count { context ->
            val first = context.trimStart().firstOrNull()
            first != null && enclosed.matches(first.toString())
        } == 2
    }

    private fun keepsNameMisheardInDialogue(row: AiPurifyInput, edit: AiPurifyEdit, inputs: List<AiPurifyInput>): Boolean {
        if (edit.type != "typo" || edit.old.length != edit.new.length) return false
        val name = incorrectSpokenName.find(row.input)?.groups?.get(1) ?: return false
        if (edit.start < name.range.first || edit.end > name.range.last + 1) return false
        val corrected = name.value.replaceRange(edit.start - name.range.first, edit.end - name.range.first, edit.new)
        return inputs.any { other ->
            other.id - row.id in 1..2 && explicitNameCorrection.find(other.input)?.groupValues?.get(1) == corrected
        }
    }

    private fun reviewedSentenceBoundary(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (!row.wholeParagraph || edit.new.isNotEmpty() || edit.old.length != 1 || edit.start == 0) return false
        val previous = row.input[edit.start - 1]
        val before = row.input.take(edit.start)
        val after = row.input.substring(edit.end)
        if (edit.old in setOf(":", "：") && after.isEmpty() && quoteDefect(before) == 0) {
            return previous in "。！？.!?" || previous in "”」』" && before.getOrNull(edit.start - 2) in "。！？.!?".toList()
        }
        return edit.old in setOf("乤", "乭", "乫", "乽") && previous in "。！？!?" && after in setOf("”", "」", "』") &&
            quoteDefect(before + after) == 0
    }

    private fun reviewedSpeakerPrefix(row: AiPurifyInput, edit: AiPurifyEdit, reviewedPrefixes: Set<Int>): Boolean {
        if (!row.wholeParagraph || edit.type != "noise" || edit.new.isNotEmpty() ||
            edit.start != 0 || edit.old.length != 1 || edit.old.single() !in interjections
        ) return false
        val speech = row.input.substring(edit.end)
        val name = dialogueName.find(speech)?.groups?.get(1) ?: return false
        return name.value in speech.substring(name.range.last + 1) &&
            reviewedPrefixes.count { it in row.id + 1..row.id + 4 } >= 3
    }

    private fun reviewConfirmsNoise(
        row: AiPurifyInput,
        edit: AiPurifyEdit,
        inputs: List<AiPurifyInput>,
        figures: Int,
        reviewedPrefixes: Set<Int>,
        ticketed: Boolean,
    ): Boolean {
        if (edit.type != "noise" || edit.new.isNotEmpty()) return false
        if (isCodedSpan(edit.old)) return true
        if (ticketed && row.wholeParagraph && edit.old == "小" &&
            row.input.getOrNull(edit.start - 1) in "“「『".toList() &&
            conditionalAdvice.containsMatchIn(row.input.substring(edit.end)) &&
            row.input.indexOf("小若", edit.start + 1) < 0 && inputs.none { it.id != row.id && "小若" in it.input }
        ) return true
        if (ticketed && row.wholeParagraph && edit.start == 1 && row.input.firstOrNull() in "“「『".toList() &&
            edit.old.length in 9..12 && edit.old.first() in "裠帬囷峮羣" &&
            edit.old.drop(1).all {
                AiPurifySourceEvidence.numericAlias(it) || it in distributorDigitVariants ||
                    it in groupNumberHomophones || it == '玐'
            } && edit.old.drop(1).toSet().size >= 6 &&
            row.input.drop(edit.end).take(2).let { it.length == 2 && it.all(::isHan) } &&
            row.input.getOrNull(edit.end + 2) in "，,。！？!?：:".toList()
        ) return true
        if (ticketed && edit.old.endsWith("君羊") && edit.old.length in 10..15 &&
            row.input.getOrNull(edit.start - 1) == '…' && row.input.getOrNull(edit.end)?.let { it in "”」』" } == true
        ) {
            val code = edit.old.dropLast(2)
            if (code.all(::isHan) && code.any { it in "壹贰貳叁參肆伍陆陸柒捌玖" } &&
                AiPurifySourceEvidence.numericHomophones(code)
            ) return true
        }
        if (ticketed && edit.old.length <= 12 && codedGroup.containsMatchIn(edit.old) && edit.old.any(::mixedMark)) return true
        if (ticketed && edit.end == row.input.length && encodedNumberTail.matches(edit.old)) return true
        if (ticketed && row.input.count(::mixedMark) >= 2 &&
            (encodedNumberTail.matches(edit.old) || romanDigits.matches(edit.old))
        ) return true
        if (ticketed && edit.old.length in 7..64 && edit.old.any { !isHan(it) && !it.isWhitespace() }) {
            val aliases = edit.old.count(AiPurifySourceEvidence::numericAlias)
            if (aliases >= 4 && aliases * 2 >= edit.old.count(::isHan)) return true
        }
        if (edit.old.length > 4 || edit.old.any { it in "…～!?！？。；“”『』〖〗【】" }) return false
        if (edit.old.none(::isHan) && (edit.old.any { unusualMark(it) || it.isDigit() } ||
                edit.old.length == 1 && edit.old.single().isAsciiLetter() || pinyinNumber.matches(edit.old))) return true
        if (edit.start == 0 && edit.old.length == 1 && edit.old[0] !in interjections &&
            reviewedPrefixes.count { kotlin.math.abs(it - row.id) <= 3 } >= 3
        ) return true
        if (ticketed && row.wholeParagraph && edit.start == 0 && edit.old in setOf("0", "０", "〇", "零") &&
            row.input.substring(edit.end).take(4) in setOf("只不过，", "只不过,")
        ) return true
        if (ticketed && edit.start == 1 && edit.old.length == 1 && dialogueTransition.containsMatchIn(row.input)) return true
        if (edit.old.all(AiPurifySourceEvidence::numericAlias) &&
            (figures >= 3 || nearbyWatermarks(row, inputs) >= 2 || row.input.count(::mixedMark) >= 2)
        ) return true
        return ticketed && edit.old.length == 1 && edit.start > 0 && edit.end < row.input.length &&
            (edit.old.first() in hanNumerals && row.input[edit.end] !in countingWords ||
                edit.old.first() !in "了着的得地呢啊呀请来去也那么不勿无莫未没" &&
                isHan(row.input[edit.start - 1]) && isHan(row.input[edit.end]))
    }

    private fun minimalReviewedTypo(row: AiPurifyInput, edit: AiPurifyEdit, ticketed: Boolean): Boolean {
        if (edit.type != "typo" || edit.old.length > 3 || edit.new.length > 3) return false
        val next = row.input.substring(edit.end)
        val previous = row.input.substring(0, edit.start)
        if (edit.new.isEmpty()) {
            if (!edit.old.all(::isHan)) return false
            if (edit.old.length > 1) {
                return next.startsWith(edit.old) || previous.endsWith(edit.old) ||
                    ticketed && previous.endsWith("为了") && edit.old.endsWith('的') &&
                    next.startsWith('不') && edit.old in next.takeWhile(::isHan).take(12)
            }
            val char = edit.old.single()
            if (char == '着') {
                val afterRepeat = (edit.old + next).dropWhile { it == char }
                return (next.startsWith(edit.old) || previous.endsWith(edit.old)) &&
                    afterRepeat.firstOrNull() !in "火急凉手落迷色想重边陆".toList()
            }
            if (char == '是' && previous.endsWith('没') && next.startsWith('有')) return true
            if (char == '的' && finishedPerception.containsMatchIn(next)) return true
            if (ticketed && char == '跟' && (previous.endsWith(char) || next.startsWith(char)) &&
                repeatedComparison.containsMatchIn(next.removePrefix("跟"))
            ) return true
            if (char in "了着的得地呢啊呀请来去也那是") return false
            if (ticketed && char !in interjections && !next.startsWith(edit.old) && !previous.endsWith(edit.old) &&
                !(char == '面' && next.startsWith("黄肌瘦")) &&
                !(char == '机' && previous.endsWith("刷卡"))
            ) return true
            if (next.startsWith(edit.old.repeat(2)) || previous.endsWith(edit.old.repeat(2))) return true
            return !next.startsWith(edit.old) && !previous.endsWith(edit.old) &&
                (edit.old in previous.takeLast(5) || edit.old in next.take(5))
        }
        if (isInstantActionInsertion(row, edit) || confirmsProgrammingLanguage(row, edit) || reviewedSingleAction(row, edit)) return true
        if (edit.old.any { !isHan(it) } || edit.new.any { !isHan(it) } || edit.old.length != edit.new.length) return false
        // Independent wording and context checks handle replacements of a whole expression.
        if (edit.old.length > 1 && edit.old.none { it in edit.new }) return false
        if (edit.old in personalPronouns && edit.new in personalPronouns) return false
        if (edit.old == "塞" && edit.new == "堵" && row.input.getOrNull(edit.end) == '嘴') return false
        if (edit.old == "边" && edit.new == "便" && previous.endsWith('那')) return false
        if (previous.lastOrNull() in "（(".toList() || next.firstOrNull() in "）)".toList()) return false
        if (previous.takeLast(1) + edit.old in protectWordPairs || edit.old + next.take(1) in protectWordPairs ||
            edit.old == "合" && next.take(10).contains("口味") ||
            edit.old == "楞" && edit.new == "愣" ||
            edit.old == "待" && edit.new == "呆" && next.startsWith("在那里") ||
            edit.old == "颤" && edit.new == "战" && previous.endsWith("心惊胆") ||
            edit.old == "腔" && edit.new == "张" && previous.endsWith('盆') ||
            edit.old == "缩" && edit.new == "晒" && previous.endsWith('被') && next.startsWith('着')
        ) return false
        return true
    }

    private fun encodedFooter(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val text = row.input
        val quoted = quotedEllipsisWatermark.matchEntire(text)?.groups?.get(2)
        val framed = quoted ?: framedWatermark.matchEntire(text)?.groups?.get(2)
        if (framed != null && framed.value.count(::unusualMark) >= 5 &&
            (quoted != null || framed.value.any { it in "{}" }) &&
            framed.value.count { it.isDigit() || markedNumeral.matches(it.toString()) } >= 4 &&
            !proseRun.containsMatchIn(framed.value) &&
            framed.value.filter(::isHan).startsWith("嗖嗦")
        ) {
            val payload = framed.value.trim()
            return AiPurifyEdit(row.id, framed.range.first + framed.value.indexOf(payload), payload, "", "noise")
        }
        val divider = dividerPayload.matchEntire(text)?.groups?.get(1)
        if (divider != null && divider.value.count(::unusualMark) >= 5 && !ordinaryProseRun.containsMatchIn(divider.value) &&
            divider.value.count { markedNumeral.matches(it.toString()) } >= 4 &&
            divider.value.count(AiPurifySourceEvidence::numericAlias) >= 3
        ) return AiPurifyEdit(row.id, divider.range.first, divider.value, "", "noise")
        val start = text.indexOfFirst { it != '…' }
        val end = text.indexOfLast { it != '…' } + 1
        if (start <= 0 || end <= start || end >= text.length) return null
        val payload = text.substring(start, end)
        if (payload.count(::mixedMark) < 6 ||
            !codedPromotion.containsMatchIn(payload.filter(::isHan)) || proseRun.containsMatchIn(payload)
        ) return null
        return AiPurifyEdit(row.id, start, payload, "", "ad")
    }

    private fun localTicket(
        row: AiPurifyInput,
        ticket: AiPurifyReviewTicket,
        edit: AiPurifyEdit,
        inputs: List<AiPurifyInput>,
    ): AiPurifyReviewTicket {
        val contextStart = (edit.start - 6).coerceAtLeast(0)
        val contextEnd = (edit.end + 6).coerceAtMost(row.input.length)
        val from = if (row.input.getOrNull(contextStart)?.isLowSurrogate() == true) contextStart - 1 else contextStart
        val end = if (row.input.getOrNull(contextEnd)?.isLowSurrogate() == true) contextEnd + 1 else contextEnd
        val old = row.input.substring(from, end)
        val new = row.input.substring(from, edit.start) + edit.new + row.input.substring(edit.end, end)
        val draft = AiPurifyRuleCandidate(row.id, edit.type, old, new)
        val changes = listOf(edit)
        return ticket.copy(draft = draft, edits = changes, observations = reviewObservations(row, draft, changes, null, inputs))
    }

    private fun tailAlternative(row: AiPurifyInput, rule: AiPurifyRuleCandidate): AiPurifyEdit? {
        val old = rule.old ?: return null
        if (rule.type != "noise" || old in row.input || !row.wholeParagraph) return null
        val match = trailingWatermark.find(row.input) ?: return null
        val new = rule.new ?: return null
        val marker = match.value
        if (!old.endsWith(marker) || !old.dropLast(marker.length).endsWith(new.takeLast(1)) ||
            deletedRanges(old, new)?.singleOrNull()?.let { old.substring(it) != marker } != false
        ) return null
        return AiPurifyEdit(row.id, match.range.first, marker, "", "noise").takeUnless { protected(row, it) }
    }

    private fun withinTicket(row: AiPurifyInput, edit: AiPurifyEdit, ticket: AiPurifyReviewTicket): Boolean {
        if (ticket.tailAlternative?.sameChange(edit) == true) return true
        if (completesReviewedCodeTail(row, edit, ticket)) return true
        if (repairsRepeatedAction(row, edit) && ticket.edits.any {
                it.start in edit.start until edit.end && it.old == edit.old.take(1) && it.new == edit.new.take(1)
            }
        ) return true
        if (restoresMissingPredicate(row, edit) && ticket.edits.any { edit.end in it.start..it.end }) return true
        if (edit.new.isNotEmpty() && ticket.edits.isNotEmpty() && ticket.edits.all { it.new.isEmpty() }) return false
        if (edit.new.isNotEmpty() && ticket.edits.any { previous ->
                previous.new.isNotEmpty() && previous.start == edit.start && previous.old == edit.old &&
                    previous.new != edit.new
            }
        ) return false
        val supplied = ticket.draft.old ?: return false
        val old = if (supplied in row.input) supplied else supplied.trim().takeIf { it.isNotEmpty() } ?: return false
        val start = row.input.indexOf(old)
        if (start < 0) {
            if (ticket.edits.isNotEmpty() || edit.old !in old) return false
            if (old.startsWith(edit.old) && confirmedNarrativeCodePrefix(row, edit)) return true
            if (edit.type == "typo" && (AiPurifySourceEvidence.confirmsReviewedDeletion(row, edit) ||
                    AiPurifySourceEvidence.confirmsReplacement(row, edit) ||
                    repairsRepeatedAction(row, edit) || completeReviewedAction(row, edit) != null)
            ) return true
            if (isRunFigure(edit) && old.length >= 12 && noiseFigures.findAll(old).take(4).count() == 4) return true
            // The first draft can misquote a neighboring word. The reviewed payload still comes from the actual row.
            return edit.type == "noise" && edit.new.isEmpty() && edit.old.length in 8..64 &&
                isCodedSpan(edit.old) && row.input.indexOf(edit.old) == edit.start &&
                row.input.indexOf(edit.old, edit.start + 1) < 0 &&
                quoteDefect(row.input.removeRange(edit.start, edit.end)) <= quoteDefect(row.input)
        }
        if (ticket.edits.any { earlier -> edit.start >= earlier.start && edit.end <= earlier.end }) return true
        // A broad replacement may contain several small fixes the locator could not safely split.
        if (ticket.edits.isNotEmpty()) return false
        if (edit.old == old && edit.new.isEmpty() && row.input.startsWith(old, edit.start)) return true
        return row.input.indexOf(old, start + 1) < 0 && edit.start >= start && edit.end <= start + old.length
    }

    private fun completesReviewedCodeTail(row: AiPurifyInput, edit: AiPurifyEdit, ticket: AiPurifyReviewTicket): Boolean {
        if (!row.wholeParagraph || edit.type != "noise" || edit.new.isNotEmpty() ||
            edit.end != row.input.length || edit.old.last() !in "！!？?" ||
            row.input.getOrNull(edit.start - 1) !in "。！？.!?".toList()
        ) return false
        val code = edit.old.dropLast(1)
        return ticket.edits.any { it.start == edit.start && it.old == code && it.type == "noise" && it.new.isEmpty() } &&
            code.count(::unusualMark) >= 2 && isCodedSpan(code)
    }

    private fun reviewObservations(
        row: AiPurifyInput,
        rule: AiPurifyRuleCandidate,
        edits: List<AiPurifyEdit>,
        alternative: AiPurifyEdit?,
        inputs: List<AiPurifyInput>,
    ): List<String> = buildList {
        val old = rule.old.orEmpty()
        val start = row.input.indexOf(old)
        when {
            old.isEmpty() || start < 0 -> add("old 在原段中找不到，不能照搬")
            row.input.indexOf(old, start + 1) >= 0 -> add("old 在原段重复，需要独立锚点")
            rule.old == rule.new -> add("首轮标出了这处原文，但没给出改动。核对是否有确切错字，存疑原样保留。")
            edits.isEmpty() -> add("改动涉及受保护结构、正文或范围过宽，未得到可执行的小改动")
            edits.size > 1 -> add("首轮跨多个位置，按本地定位逐处判断")
        }
        if (alternative != null) add("原段实际段尾有对应夹码，可核对给出的段尾位置")
        if (edits.any { it.type == "typo" && it.new.isNotEmpty() && !direct(row, it) }) {
            add("原词由正常汉字组成，需要上下文证明是错字或明确漏字")
        }
        if (edits.any { it.type == "noise" && it.old.all(::isHan) }) {
            add("删除涉及汉字，核对是否为正常词、数量、称呼或原文语气")
        }
        if (edits.any { it.type == "noise" && it.new.isEmpty() } &&
            decoratedGroupBeforeContrast(row)?.let { group -> edits.any(group::sameChange) } == true
        ) {
            add("段首有群标签、异形数字和夹在数字间的大写符号。删码边界在转折词前，保留后面的转折句。")
        }
        edits.mapNotNull { establishedNickname(row, it, inputs) }.distinct().forEach {
            add("同批原文多次在不同语境使用「$it」，核对是否为作者固定称呼")
        }
        edits.filter { it.type == "noise" && it.new.isEmpty() }
            .mapNotNull { joinedPhrase(row, it, inputs) }.distinct().take(3).forEach {
                add("删除后两侧连成「$it」，可在本段后文或同批正文找到原样用法")
            }
    }

    private fun cues(row: AiPurifyInput): List<AiPurifyCue> {
        val text = row.input
        if (text.isBlank() || titleLine.containsMatchIn(text)) return emptyList()
        val found = mutableListOf<AiPurifyCue>()
        fun add(start: Int, end: Int, reason: String) {
            if (start >= end) return
            val span = AiPurifyEdit(row.id, start, text.substring(start, end), "", "noise")
            if (!protected(row, span)) found += AiPurifyCue(start, span.old, reason)
        }
        for ((pattern, reason) in listOf(
            promotion to "疑似引流", repeatedParticle to "相邻字重复", reflexiveIntrusion to "反身代词前有多余字",
            strayPrefix to "段首夹入字符", trailingWatermark to "句末标点后有字符",
            speechAttribution to "引语前的发话动词", spokenSequence to "叙述中的说罢与语气词",
        )) {
            pattern.findAll(text).forEach { add(it.range.first, it.range.last + 1, reason) }
        }
        if (text.last() in "+±^=" && text.getOrNull(text.lastIndex - 1)?.let(::isHan) == true) {
            add(text.lastIndex, text.length, "段尾有孤立运算符")
        }
        val unusual = text.indices.filter { unusualMark(text[it]) || text[it] == '\uFFFD' }
        unusual.forEach { add(it, it + 1, "单个异形字符") }
        if (unusual.isNotEmpty() || looseLatin.findAll(text).take(3).count() == 3) {
            looseLatin.findAll(text).forEach { add(it.range.first, it.range.last + 1, "夹在正文中的字母") }
        }
        if (embeddedPinyin.findAll(text).take(3).count() == 3) {
            embeddedPinyin.findAll(text).forEach { add(it.range.first, it.range.last + 1, "多处数字拼音") }
        }
        return found.distinctBy { it.start to it.text }.sortedBy { it.start }.take(20)
    }

    private fun inferUntypedTypo(row: AiPurifyInput, draft: AiPurifyRuleCandidate): AiPurifyEdit? {
        val old = draft.old ?: return null
        val new = draft.new ?: return null
        if (old.length !in 1..12 || new.length > 12 || !old.all(::isHan) || !new.all(::isHan)) return null
        val start = row.input.indexOf(old)
        if (start < 0 || row.input.indexOf(old, start + 1) >= 0) return null
        return locate(row, draft.copy(type = "typo"), keepCodedSpans = true).singleOrNull()?.takeIf {
            it.type == "typo" && it.old.length <= 3 && it.new.length <= 3 &&
                it.start >= start && it.end <= start + old.length &&
                old.replaceRange(it.start - start, it.end - start, it.new) == new
        }
    }

    private fun locate(
        row: AiPurifyInput,
        rule: AiPurifyRuleCandidate,
        keepCodedSpans: Boolean = false,
        confirmedRun: Boolean = false,
        reviewScope: List<AiPurifyEdit> = emptyList(),
    ): List<AiPurifyEdit> {
        val suppliedOld = rule.old?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val suppliedNew = rule.new ?: return emptyList()
        val unescape = suppliedOld !in row.input && "\\\\" in suppliedOld
        val rawOld = if (unescape) suppliedOld.replace("\\\\", "\\") else suppliedOld
        val parsedNew = if (unescape) suppliedNew.replace("\\\\", "\\") else suppliedNew
        val type = when (val kind = rule.type?.trim()?.lowercase()) {
            "n", "夹码", "水印" -> "noise"
            "t", "错字" -> "typo"
            "a", "广告", "引流" -> "ad"
            null, "" -> if (rawOld.count(::mixedMark) >= 3 &&
                deletedRanges(rawOld.foldAnchorTypography(), parsedNew.foldAnchorTypography()) != null
            ) "noise" else null
            else -> kind
        }
        if (rawOld == parsedNew || type !in setOf("typo", "noise", "ad") || '\n' in parsedNew || '\r' in parsedNew) {
            return emptyList()
        }
        val exact = row.input.indexOf(rawOld)
        val ticketStart = if (exact >= 0 && row.input.indexOf(rawOld, exact + 1) >= 0) {
            reviewScope.singleOrNull { earlier ->
                earlier.old == rawOld && earlier.new == parsedNew && row.input.startsWith(rawOld, earlier.start)
            }?.start
        } else null
        val allowEquivalentAnchor = exact < 0 && type != "typo" && rawOld.count(::mixedMark) >= 3
        val anchorSource = if (allowEquivalentAnchor) row.input.foldAnchorTypography() else row.input
        val anchorOld = if (allowEquivalentAnchor) rawOld.foldAnchorTypography() else rawOld
        val start = ticketStart ?: if (allowEquivalentAnchor) anchorSource.indexOf(anchorOld) else exact
        if (start < 0) return emptyList()
        val old = row.input.substring(start, start + rawOld.length)
        val next = row.input.substring(start + old.length)
        val literalDeletions = deletedRanges(old, parsedNew)
        val duplicatedSuffix = if (literalDeletions == null) {
            next.firstOrNull()?.takeIf { suffix ->
                if (!parsedNew.endsWith(suffix)) return@takeIf false
                if (type == "typo") {
                    // The unchanged full stop is already immediately after the anchor.
                    suffix == '。' && isHan(old.lastOrNull()) && parsedNew.dropLast(1) == old.dropLast(1)
                } else {
                    (isHan(suffix) || suffix in "，。！？、；,.!?;:") &&
                        old.length >= 8 && parsedNew.length >= 2 && deletedRanges(old, parsedNew.dropLast(1)) != null
                }
            }
        } else null
        val new = if (duplicatedSuffix != null) parsedNew.dropLast(1) else parsedNew
        if (ticketStart == null && anchorSource.indexOf(anchorOld, start + 1) >= 0) {
            return if (!allowEquivalentAnchor && type == "noise" && new.isEmpty()) repeatedWatermark(row, old)
            else emptyList()
        }

        if (type == "ad" && new.isEmpty() && isStandaloneAd(row, old)) {
            return listOf(AiPurifyEdit(row.id, start, old, "", "ad"))
        }

        val deletions = (if (duplicatedSuffix == null) literalDeletions else deletedRanges(old, new)) ?: if (type != "typo") {
            // Treat model substitutions of quote typography as alignment hints only.
            deletedRanges(old.foldAnchorTypography(), new.foldAnchorTypography())
        } else null
        if (deletions != null) {
            val kind = if (type == "typo") "typo" else "noise"
            val framed = if (kind == "noise" && promotion.containsMatchIn(old)) embeddedPromotions(row.input) else emptyList()
            val numeric = kind == "noise" && deletions.count { range ->
                old.substring(range).all { watermarkNumeral.matches(it.toString()) }
            } >= 3 && deletions.any { range -> enclosed.containsMatchIn(old.substring(range)) }
            val edits = deletions.flatMap { range ->
                val embedded = framed.filter { it.first >= start + range.first && it.last <= start + range.last }
                when {
                    embedded.isNotEmpty() -> embedded.flatMap { deletion(row, row.input, it, 0, kind) }
                    numeric && (!keepCodedSpans || !isCodedSpan(old.substring(range))) &&
                        markedNumeral.containsMatchIn(old.substring(range)) &&
                        old.substring(range).any { isHan(it) && !watermarkNumeral.matches(it.toString()) } ->
                        markedNumeral.findAll(old.substring(range)).flatMap { marker ->
                            deletion(row, old, (marker.range.first + range.first)..(marker.range.last + range.first), start, kind)
                        }.toList()
                    else -> {
                        val interjectionPrefix = kind == "typo" && row.wholeParagraph && start + range.first == 0 &&
                            pinyinNumber.matches(old.substring(range)) &&
                            shortInterjection.matches(row.input.substring(range.last + 1))
                        deletion(row, old, range, start, if (interjectionPrefix) "noise" else kind,
                            keepCodedSpans, confirmedRun)
                    }
                }
            }
            return edits
        }
        // The model sometimes bundles a stray prefix with a separate change in the sentence.
        val prefixOnly = if (start == 0 && strayPrefix.containsMatchIn(old) && old.length >= 5 &&
            new.startsWith(old.substring(1, 5))
        ) deletion(row, old, 0..0, start, "noise") else emptyList()
        val prefix = old.commonPrefixWith(new).length
        val suffix = old.substring(prefix).commonSuffixWith(new.substring(prefix)).length
        val left = old.substring(prefix, old.length - suffix)
        val right = new.substring(prefix, new.length - suffix)
        if (type == "typo" && keepCodedSpans) {
            val separate = separateReviewedTypos(row, start + prefix, left, right)
            if (separate.isNotEmpty()) return separate
        }
        if (type != "typo") {
            val offset = start + prefix
            if (markedPromotionPayload(left) && (right.length <= 2 || right.isEmpty()) &&
                (!keepCodedSpans || old.length == left.length || right.isEmpty())
            ) {
                return deletion(row, old, prefix until old.length - suffix, start, "noise")
            }
            if (old.length in 14..512 && new.length in 1..old.length &&
                (old.count(::mixedMark) >= 4 || keepCodedSpans)
            ) {
                val ranges = isolatedDeletions(old, new)
                val numeric = ranges.filter { range -> range.first == range.last &&
                    watermarkNumeral.matches(old[range.first].toString()) }
                val reviewSeparatedDigits = keepCodedSpans && numeric.size >= 5 &&
                    numeric.count { markedNumeral.matches(old[it.first].toString()) } >= 3
                val separated = ranges.filter { range ->
                    val span = old.substring(range)
                    markedPromotionPayload(span) || keepCodedSpans && isCodedSpan(span) ||
                        reviewSeparatedDigits && range in numeric
                }.flatMap { range -> deletion(row, old, range, start, "noise", keepCodedSpans) }
                if (separated.isNotEmpty()) return separated
            }
            if (type == "noise" && left.singleOrNull()?.let { it in "+±^=" } == true &&
                right.length == 1 && right.first() in "。！？.!?" && offset + 1 == row.input.length &&
                isHan(row.input.getOrNull(offset - 1))
            ) return deletion(row, row.input, offset..offset, 0, "noise")
            // A mislabeled replacement still has to satisfy the ordinary typo evidence.
            if (type != "noise" || !isHan(left.singleOrNull()) || !isHan(right.singleOrNull())) return emptyList()
        }
        // A missing letter keeps an original anchor on one side of the insertion.
        val anchor = if (left.isEmpty()) (prefix - 1).coerceAtLeast(0) else prefix
        val edit = AiPurifyEdit(
            row.id, start + anchor,
            old.substring(anchor, old.length - suffix).ifEmpty { old.substring(anchor, anchor + 1) },
            if (left.isNotEmpty()) right else if (prefix == 0) right + old[0] else old[anchor] + right,
            "typo",
        )
        if (left == "另" && reflexiveIntrusion.findAll(row.input).any { it.range.first == edit.start }) {
            return prefixOnly + deletion(row, row.input, edit.start until edit.end, 0, "noise")
        }
        val reviewedIdiom = keepCodedSpans && left.length == 3 && right.length == 3 &&
            left.all(::isHan) && right.all(::isHan) && deletedRanges(left, right.take(2))?.sumOf { it.count() } == 1
        val reviewedReduplication = keepCodedSpans && type == "typo" && repairsRepeatedAction(row, edit)
        val reviewedInstant = keepCodedSpans && isInstantActionInsertion(row, edit)
        val reviewedAction = keepCodedSpans && reviewedSingleAction(row, edit)
        if (type == "typo" && (confirmsProgrammingLanguage(row, edit) ||
                AiPurifySourceEvidence.confirmsReplacement(row, edit) ||
                keepCodedSpans && restoresWarning(row, edit)) && !protected(row, edit)
        ) return listOf(edit)
        if (left.isEmpty() && !shortHan.matches(right) ||
            left.isNotEmpty() && !reviewedIdiom && !reviewedReduplication && (!shortHan.matches(left) || !shortHan.matches(right)) ||
            !reviewedInstant && !reviewedAction && (plainNumeral.containsMatchIn(edit.old) || plainNumeral.containsMatchIn(edit.new)) ||
            old.contains('幺') && right == "吗" ||
            preservesOriginalWording(row, edit, left, right) ||
            protected(row, edit)
        ) return prefixOnly
        return prefixOnly + edit
    }

    private fun isInstantActionInsertion(row: AiPurifyInput, edit: AiPurifyEdit): Boolean =
        edit.type == "typo" && edit.new == edit.old + "一" &&
            instantAction.containsMatchIn(row.input.substring(0, edit.end)) &&
            row.input.getOrNull(edit.end)?.let { it in suddenAction } == true

    private fun repairsRepeatedAction(row: AiPurifyInput, edit: AiPurifyEdit): Boolean =
        when (row.input.getOrNull(edit.end)) {
            '头' -> edit.old == "咬了咬" && edit.new == "摇了摇"
            '肩' -> edit.old == "怂了怂" && edit.new == "耸了耸"
            else -> false
        }

    private fun completeReviewedAction(row: AiPurifyInput, edit: AiPurifyEdit): AiPurifyEdit? {
        if (edit.type != "typo" || edit.old !in setOf("咬", "怂") || edit.new !in setOf("摇", "耸")) return null
        val repeated = "${edit.old}了${edit.old}"
        val start = listOf(edit.start - 2, edit.start).filter { at ->
            at >= 0 && row.input.startsWith(repeated, at)
        }.singleOrNull() ?: return null
        val whole = edit.copy(start = start, old = repeated, new = "${edit.new}了${edit.new}")
        return whole.takeIf { repairsRepeatedAction(row, it) }
    }

    private fun confirmsProgrammingLanguage(row: AiPurifyInput, edit: AiPurifyEdit): Boolean =
        edit.old == "e" && edit.new == "a" && row.input.substring(0, edit.start).endsWith("《Jav") &&
            row.input.substring(edit.end).startsWith("基础") && "C语言" in row.input

    private fun restoresWarning(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.old != "需要" || edit.new != "无需" || !row.input.startsWith("冲动", edit.end)) return false
        val previous = row.input.substring(0, edit.start)
        return recoverableSituation.containsMatchIn(previous) && previous.contains("拉住")
    }

    private fun restoresMissingPredicate(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.type != "typo") return false
        return when (edit.old to edit.new) {
            "便" to "便见" -> locativeObject.containsMatchIn(row.input.substring(edit.end))
            "的" to "的是" -> pendingDecision.containsMatchIn(row.input.take(edit.start)) &&
                nextAction.containsMatchIn(row.input.substring(edit.end))
            else -> false
        }
    }

    private fun separateReviewedTypos(row: AiPurifyInput, start: Int, old: String, new: String): List<AiPurifyEdit> {
        if (old.length !in 4..80 || new.length !in 3..80) return emptyList()
        val costs = editDistances(old, new)
        if (costs.last().last() !in 2..4) return emptyList()
        val changes = mutableListOf<AiPurifyEdit>()
        var i = old.length
        var j = new.length
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && old[i - 1] == new[j - 1] && costs[i][j] == costs[i - 1][j - 1]) {
                i--
                j--
                continue
            }
            val substitution = i > 0 && j > 0 && costs[i][j] == costs[i - 1][j - 1] + 1
            val deletion = i > 0 && costs[i][j] == costs[i - 1][j] + 1
            val insertion = j > 0 && costs[i][j] == costs[i][j - 1] + 1
            if (insertion || substitution == deletion) return emptyList()
            val original = old[--i].toString()
            val replacement = if (substitution) new[--j].toString() else ""
            val edit = AiPurifyEdit(row.id, start + i, original, replacement, "typo")
            if (!original.all(::isHan) || replacement.any { !isHan(it) } ||
                plainNumeral.containsMatchIn(original + replacement) ||
                preservesOriginalWording(row, edit, original, replacement) || protected(row, edit) ||
                changes.lastOrNull()?.let { it.start - edit.end < 2 } == true
            ) return emptyList()
            changes += edit
        }
        return changes.asReversed().takeIf { it.size >= 2 }.orEmpty()
    }

    private fun preservesOriginalWording(row: AiPurifyInput, edit: AiPurifyEdit, old: String, new: String): Boolean {
        if (old in readableModifiers || old.count { it in "不没无未非" } != new.count { it in "不没无未非" }) {
            return true
        }
        if ("局束" in row.input) {
            val left = row.input.getOrNull(edit.start - 1)?.toString().orEmpty()
            val right = row.input.getOrNull(edit.end)?.toString().orEmpty()
            if ("局束" in left + old + right && "局束" !in left + new + right) return true
        }
        if (old.length != 1 || new.length != 1) return false
        if (old == "的" && new == "得" &&
            mistakenModalParticle.findAll(row.input).any { it.groups[1]?.range?.first == edit.start }
        ) return false
        if (AiPurifySourceEvidence.confirmsParticleSyntax(row, edit)) return false
        val after = row.input.substring(edit.end)
        val before = row.input.getOrNull(edit.start - 1)
        return old[0] in surnames && new[0] in surnames &&
            after.take(2).let { it.length == 2 && it.all { char -> han.matches(char.toString()) } } ||
            old[0] in "的地得了" && new[0] in "的地得了" ||
            old[0] in "型形" && new[0] in "型形" ||
            before == old[0] || after.startsWith(old) ||
            before in listOf('我', '你', '他', '她', '它') && after.startsWith("自己")
    }

    private fun embeddedPromotions(text: String): List<IntRange> = boundedPromotion.findAll(text).mapNotNull { match ->
        val payload = match.groups[2] ?: return@mapNotNull null
        payload.range.takeIf { looksLikeEmbeddedPromotion(payload.value) }
    }.toList()

    private fun deletion(
        row: AiPurifyInput,
        old: String,
        range: IntRange,
        start: Int,
        type: String,
        keepCodedSpans: Boolean = false,
        confirmedRun: Boolean = false,
    ): List<AiPurifyEdit> {
        val anchor = start + range.first
        val rawRemoved = old.substring(range.first, range.last + 1)
        if (type == "noise" && rawRemoved.first() in "”」』" &&
            row.input.getOrNull(anchor - 1) in "。！？!?…".toList() &&
            row.input.drop(anchor + rawRemoved.length).isBlank()
        ) {
            val quotes = rawRemoved.takeWhile { it in "”」』" }.length
            val end = anchor + rawRemoved.length
            if (isCodedSpan(rawRemoved.drop(quotes)) &&
                quoteDefect(row.input.removeRange(anchor, end)) > quoteDefect(row.input) &&
                quoteDefect(row.input.removeRange(anchor + quotes, end)) <= quoteDefect(row.input)
            ) return deletion(row, old, (range.first + quotes)..range.last, start, type, keepCodedSpans, confirmedRun)
        }
        if (type == "noise" && rawRemoved.last() in "”」』" &&
            row.input.drop(anchor + rawRemoved.length).isBlank() && isCodedSpan(rawRemoved.dropLast(1))
        ) {
            val end = anchor + rawRemoved.length
            if (quoteDefect(row.input.removeRange(anchor, end - 1)) < quoteDefect(row.input.removeRange(anchor, end))) {
                return deletion(row, old, range.first until range.last, start, type, keepCodedSpans, confirmedRun)
            }
        }
        val divider = if (type == "noise" && narrativeDashCue.containsMatchIn(row.input.take(anchor))) {
            splitNarrativeDash.find(rawRemoved)?.groups?.get(2)
        } else null
        if (divider != null) {
            val code = AiPurifyEdit(row.id, anchor + divider.range.first, divider.value, "", type)
            val rest = (range.first + 3)..range.last
            return listOf(code) + if (rest.isEmpty()) emptyList()
            else deletion(row, old, rest, start, type, keepCodedSpans, confirmedRun)
        }
        val removed = if (type == "noise" && rawRemoved.length == 2 && rawRemoved.last() == '…' &&
            (AiPurifySourceEvidence.numericAlias(rawRemoved.first()) || markedNumeral.matches(rawRemoved.take(1))) &&
            row.input.getOrNull(anchor - 1) == '…' &&
            row.input.getOrNull(anchor + rawRemoved.length) in listOf('”', '」', '』')
        ) rawRemoved.dropLast(1) else rawRemoved
        val trimmed = removed.trim().let { text ->
            if (type == "noise" && (text.count(::mixedMark) >= 3 || obfuscated(text))) text.trim('…') else text
        }.let { text ->
            val right = row.input.substring(anchor + removed.indexOf(text) + text.length)
            if (type == "noise" && text.length >= 7 && text.last() in "，,。！？；" &&
                text.dropLast(1).count(::mixedMark) >= 3 && isHan(right.firstOrNull())
            ) text.dropLast(1) else text
        }.let { text ->
            val startOfText = anchor + removed.indexOf(text)
            val following = row.input.substring(startOfText + text.length)
            if (type == "noise" && text.length >= 6 && text.first() in "我你他她它您" &&
                obfuscated(text) && (grammaticalPronoun.containsMatchIn(row.input.substring(0, startOfText)) ||
                    followingAuxiliary.containsMatchIn(following))
            ) text.drop(1) else text
        }.let { text ->
            val following = row.input.getOrNull(anchor + removed.indexOf(text) + text.length)
            if (type == "noise" && text.length >= 8 && text.first() in "上下这那" && following == '次' &&
                markedPromotionPayload(text.drop(1))
            ) text.drop(1) else text
        }.let { text ->
            if (type == "noise" && text.length >= 8 && text.endsWith('俩') &&
                repeatedCodedPronoun.containsMatchIn(row.input.substring(0, anchor + removed.indexOf(text))) &&
                text.count(::mixedMark) >= 4
            ) text.dropLast(1) else text
        }.let { text ->
            val at = anchor + removed.indexOf(text)
            if (type == "noise" && text.length >= 8 && text.endsWith('着') &&
                row.input.getOrNull(at + text.length) in "。！？!?".toList() &&
                codedGroup.containsMatchIn(text) && interruptedAspect.containsMatchIn(row.input.take(at))
            ) text.dropLast(1) else text
        }
        val mixedStart = anchor + removed.indexOf(trimmed)
        val mixedEnd = mixedStart + trimmed.length
        if (keepCodedSpans && type == "noise" && isCodedSpan(trimmed)) {
            val edit = AiPurifyEdit(row.id, mixedStart, trimmed, "", type)
            if ((!row.wholeParagraph || trimmed.length < row.input.length) && !protected(row, edit, mixed = true) &&
                quoteDefect(row.input.removeRange(mixedStart, mixedEnd)) <= quoteDefect(row.input)
            ) return listOf(edit)
        }
        val explicitPromotion = type == "noise" && (isMaskedPromotion(row, mixedStart, mixedEnd, trimmed) ||
            markedPromotionPayload(trimmed))
        val mixed = type == "noise" && (explicitPromotion || isMixedWatermark(row, mixedStart, mixedEnd, trimmed))
        // Spaces between unrelated changes belong to the source. Spaces inside a recognized polluting payload belong to it.
        if (type == "noise" && (mixed || obfuscated(trimmed))) {
            val edit = AiPurifyEdit(row.id, mixedStart, trimmed, "", type)
            if (trimmed.isNotEmpty() && !protected(row, edit, mixed) &&
                (trimmed.length != row.input.length || !row.wholeParagraph)
            ) return listOf(edit)
        }
        return nonWhite.findAll(removed).mapNotNull { match ->
            val edit = AiPurifyEdit(row.id, anchor + match.range.first, match.value, "", type)
            val codeInQuantity = keepCodedSpans && isRunFigure(edit) &&
                (confirmedRun || foreignFigureInQuantity(row.input, edit))
            edit.takeUnless { protected(row, it, quantityIsParticle = codeInQuantity) ||
                edit.old.length == row.input.length && row.wholeParagraph }
        }.toList()
    }

    private fun foreignFigureInQuantity(text: String, edit: AiPurifyEdit): Boolean {
        val left = text.getOrNull(edit.start - 1)
        val suffix = text.substring(edit.end)
        val next = suffix.firstOrNull()
        return left in "这那哪".toList() && next == '里' ||
            left == '今' && next == '日' && text.count(::mixedMark) >= 2 ||
            next == '一' && edit.old != "一" && suffix.getOrNull(1) in countingWords.toList() ||
            left == '一' && edit.old.first() in "二三四五六七八九" && next in countingWords.toList() ||
            left == '两' && edit.old.first() in "一二三四五六七八九" && next in countingWords.toList() ||
            suffix.startsWith("只敢") || suffix.startsWith("只能") || suffix.startsWith("只不过") ||
            interruptsMannerIdiom(text, edit)
    }

    private fun interruptsMannerIdiom(text: String, edit: AiPurifyEdit): Boolean =
        edit.old.singleOrNull()?.isDigit() == true && interruptedMannerIdiom.matchAt(text, edit.end) != null &&
            text.getOrNull(edit.start - 1) in "他它".toList() && text.getOrNull(edit.start - 2) in "杀打闹搅拼斗".toList()

    private fun isCodedSpan(text: String): Boolean {
        if (text.length !in 4..96) return false
        if (isGroupChatPayload(text)) return true
        if (ordinaryProseRun.containsMatchIn(text)) return false
        val symbols = text.count { mixedMark(it) || it in "[]{}|#’•●○◎〺⊙〗◆〽〹〔〕'\"" }
        val letters = text.count { it.isAsciiLetter() || it in 'Ａ'..'Ｚ' || it in 'ａ'..'ｚ' }
        val numbers = text.count { markedNumeral.matches(it.toString()) }
        val aliases = text.count(AiPurifySourceEvidence::numericAlias)
        return markedPromotionPayload(text) ||
            AiPurifySourceEvidence.numericHomophones(text) && symbols + letters + numbers >= 2 ||
            aliases >= 4 && codedGroup.containsMatchIn(text) && letters >= 2 ||
            symbols >= 3 && (letters + numbers >= 2 || text.count(::unusualMark) >= 4 ||
                wholeCodedName.containsMatchIn(text.filter(::isHan))) ||
            symbols >= 2 && numbers > 0 && text.any(Char::isWhitespace) && aliases >= 5 ||
            aliases >= 5 && (wholeCodedName.containsMatchIn(text.filter(::isHan)) || letters >= 4 && symbols > 0) ||
            text.length <= 6 && symbols + numbers >= 3 && text.filter(::isHan).all(AiPurifySourceEvidence::numericAlias)
    }

    private fun decoratedGroupBeforeContrast(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val match = markedGroupBeforeContrast.find(row.input) ?: return null
        val payload = match.groups[1]!!
        val left = match.groupValues[2].filterNot(Char::isWhitespace)
        val right = match.groupValues[3].filterNot(Char::isWhitespace)
        val figures = left + right
        if (left.length < 5 || right.length < 2 || figures.length !in 8..12 ||
            figures.count { it in '①'..'⒛' } < 2 ||
            figures.any { !markedNumeral.matches(it.toString()) && !AiPurifySourceEvidence.numericAlias(it) &&
                it !in distributorDigitVariants && it !in groupNumberHomophones
            }
        ) return null
        return AiPurifyEdit(row.id, payload.range.first, payload.value.trimEnd(), "", "noise")
            .takeUnless { protected(row, it, mixed = true) }
    }

    private fun isGroupChatPayload(text: String): Boolean {
        if (text.length !in 8..42 || text.any { it in "。！？“”「」" }) return false
        val label = disguisedGroupChat.find(text) ?: return false
        if (label.range.first != 0 && label.range.last != text.lastIndex) return false
        val payload = text.removeRange(label.range)
        val figures = payload.count(AiPurifySourceEvidence::numericAlias)
        if (figures >= 8 && figures >= payload.length - 2 && payload.any { it in '〡'..'〩' }) return true
        if (figures < 4 || ordinaryProseRun.containsMatchIn(text)) return false
        val letters = payload.count { it.isAsciiLetter() }
        return letters >= 2 || letters == 1 && markedNumeral.containsMatchIn(payload)
    }

    private fun belongsToSplitPinyin(full: AiPurifyEdit, part: AiPurifyEdit): Boolean {
        if (part.old.length != 1 || !part.old[0].isAsciiLetter() || !full.enclosesNoise(part) ||
            !isGroupChatPayload(full.old)
        ) return false
        val offset = part.start - full.start
        return splitNumericPinyin.findAll(full.old).any { token ->
            offset in token.range && pinyinNumber.matches(token.value.filterNot(Char::isWhitespace))
        }
    }

    private fun deletedRanges(old: String, new: String): List<IntRange>? {
        val ranges = mutableListOf<IntRange>()
        var position = 0
        for (char in new) {
            val next = old.indexOf(char, position)
            if (next < 0) return null
            if (position < next) ranges.add(position until next)
            position = next + 1
        }
        if (position < old.length) ranges.add(position until old.length)
        return ranges
    }

    private fun editDistances(old: String, new: String): Array<IntArray> {
        val costs = Array(old.length + 1) { IntArray(new.length + 1) }
        for (i in 0..old.length) costs[i][0] = i
        for (j in 0..new.length) costs[0][j] = j
        for (i in 1..old.length) {
            val current = costs[i]
            val preceding = costs[i - 1]
            for (j in 1..new.length) {
                current[j] = minOf(preceding[j] + 1, current[j - 1] + 1,
                    preceding[j - 1] + if (old[i - 1] == new[j - 1]) 0 else 1)
            }
        }
        return costs
    }

    /** A rewritten proposal may still contain a separately identifiable watermark. */
    private fun isolatedDeletions(old: String, new: String): List<IntRange> {
        val costs = editDistances(old, new)
        var i = old.length
        var j = new.length
        val ranges = mutableListOf<IntRange>()
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && old[i - 1] == new[j - 1]) {
                i--
                j--
            } else if (i > 0 && costs[i][j] == costs[i - 1][j] + 1) {
                val end = i
                do { i-- } while (i > 0 && costs[i][j] == costs[i - 1][j] + 1 &&
                    (j == 0 || old[i - 1] != new[j - 1]))
                ranges += i until end
            } else if (i > 0 && j > 0 && costs[i][j] == costs[i - 1][j - 1] + 1) {
                i--
                j--
            } else j--
        }
        return ranges.asReversed()
    }

    private fun protected(
        row: AiPurifyInput,
        edit: AiPurifyEdit,
        mixed: Boolean = false,
        quantityIsParticle: Boolean = false,
    ): Boolean {
        if (edit.type == "typo" &&
            (edit.old == "力" && edit.new == "力气" || edit.old.isEmpty() && edit.new == "气") &&
            edit.end in 1..row.input.length &&
            row.input.getOrNull(edit.end).let { it == null || it in "，,。！？；”」" } &&
            forceAsDirectObject.containsMatchIn(row.input.substring((edit.end - 8).coerceAtLeast(0), edit.end))
        ) return true
        val prefix = row.before.orEmpty()
        val text = prefix + row.input + row.after.orEmpty()
        val from = prefix.length + edit.start
        val to = from + edit.old.length
        if (titleLine.containsMatchIn(row.input)) return true
        if (edit.start == 0 && standaloneNumber.containsMatchIn(row.input)) return true
        fun intersects(match: MatchResult) = match.range.first < to && from <= match.range.last
        return !quantityIsParticle && quantity.findAll(text).any(::intersects) &&
            !AiPurifySourceEvidence.confirmsRepeatedYearUnit(row, edit) ||
            edit.old.any { it in "+＋" } && ageLowerBound.findAll(text).any(::intersects) ||
            edit.new.isEmpty() && edit.old.all { it in '0'..'9' || it in '０'..'９' } &&
            plainTitleWithNumber.findAll(text).any(::intersects) ||
            redactionMention.containsMatchIn(text) && namedRedaction.findAll(text).any(::intersects) ||
            overlapsWrittenProportion(text, from, edit) || numericComparison.findAll(text).any(::intersects) ||
            parenthesizedMeasurement.findAll(text).any(::intersects) ||
            scoreQuestion.findAll(text).any(::intersects) || writtenZeroCount.findAll(text).any(::intersects) ||
            measuredPrecision.findAll(text).any { match ->
                val range = match.groups[1]!!.range
                range.first < to && from <= range.last
            } ||
            measuredValue.findAll(text).any { match ->
                val range = match.groups[1]!!.range
                range.first < to && from <= range.last
            } ||
            countedAnimal.findAll(text).any(::intersects) ||
            conventionalCode.findAll(text).any(::intersects) ||
            structural.findAll(text).filter(::intersects).any { match ->
                if (!mixed || match.range.first <= from || match.range.last + 1 >= to) true
                else if (match.value == "==" && markedPromotionPayload(edit.old) &&
                    encodedPromotion.find(edit.old)?.range?.first == 0 &&
                    edit.old.takeLast(8).count(::mixedMark) >= 2 && !ordinaryProseRun.containsMatchIn(edit.old)
                ) false
                else match.value.any { it !in "—─━=~～＿_＊*－-" } || match.value.toSet().size < 2
            }
    }

    private fun String.foldAnchorTypography() = map { char ->
        when (char) {
            in "“”＂" -> '"'
            in '！'..'～' -> (char.code - 0xFEE0).toChar()
            else -> char
        }
    }.joinToString("")

    private fun sourceConfirmed(
        inputs: List<AiPurifyInput>,
        drafts: List<AiPurifyEdit>,
        proofFooters: Collection<AiPurifyEdit>,
        modelRules: List<AiPurifyRuleCandidate>,
        wordingById: Map<Int, List<AiPurifyEdit>>,
    ): List<AiPurifyEdit> {
        val rows = inputs.associateBy { it.id }
        val hints = drafts.groupBy { it.id }
        val codedArrows = inputs.filter { row ->
            row.wholeParagraph && row.input.any { it in "↑↓↗↘" } &&
                row.input.count(::mixedMark) >= 5 && isCodedSpan(row.input)
        }
        val exact = inputs.flatMap { row ->
            val text = row.input
            val rowDrafts = hints[row.id].orEmpty()
            val figures = noiseFigures.findAll(text).toList()
            val dense = row.wholeParagraph && figures.count { it.value != "气" } >= 6 && figures.count {
                markedNumeral.matches(it.value) || it.value.length > 1 ||
                    it.value.single() in soundLikeNumber && it.value != "气"
            } >= 4
            buildList {
                if (row.wholeParagraph && orphanPlus.containsMatchIn(text) &&
                    text.none { it.isAsciiLetter() || it.isDigit() || it in "^=±＋" }
                ) add(AiPurifyEdit(row.id, text.lastIndex, "+", "", "noise"))
                codedFooter(row, dense)?.let(::add)
                promotionBeforeQuestion(row)?.let(::add)
                if (row.wholeParagraph) {
                    inlineGroupBeforeProse(row)?.let(::add)
                    addAll(verifiedParenthesizedGroupLinks(row))
                    verifiedGroupLabelBeforeIndent(row)?.let(::add)
                    verifiedQuestionTailGroup(row)?.let(::add)
                    verifiedGroupBeforeAdditionalClause(row)?.let(::add)
                    confirmedPlainDialoguePrefix(row, rows)?.let(::add)
                    confirmedSceneTransitionPrefix(row, rows)?.let(::add)
                    inlineHeadingCode(row, inputs)?.let(::add)
                    confirmedDigitAfterMarkedParagraphs(row, rows)?.let(::add)
                    confirmedNameAfterCodePrefix(row, rows)?.let(::add)
                    confirmedGroupCodeBeforeNote(row, rows)?.let(::add)
                    markedTimePassage.find(text)?.groups?.get(1)?.let { marker ->
                        if (hasMarkedParagraphCluster(row, rows, 1..4)) {
                            val edit = AiPurifyEdit(row.id, 0, marker.value, "", "noise")
                            if (!protected(row, edit)) add(edit)
                        }
                    }
                    confirmedVerseLead(row, rows, inputs)?.let(::add)
                    text.firstOrNull()?.takeIf { it in hanNumerals }?.let { digit ->
                        val prefix = AiPurifyEdit(row.id, 0, digit.toString(), "", "noise")
                        if (confirmedNarrativeCodePrefix(row, prefix) && !protected(row, prefix)) add(prefix)
                    }
                    confirmedQuotedTail(row, inputs)?.let(::add)
                    confirmedVerseTail(row, inputs)?.let(::add)
                    appendedDistributorCode(row)?.let(::add)
                    leadingDistributorCode(row)?.let(::add)
                    interruptedTimePromotion(row)?.let(::add)
                    if (codedArrows.isNotEmpty()) arrowInsideWord.findAll(text).forEach { mark ->
                        val edit = AiPurifyEdit(row.id, mark.range.first, mark.value, "", "noise")
                        if (codedArrows.any { it.id != row.id && kotlin.math.abs(it.id - row.id) <= 5 && mark.value in it.input } &&
                            joinedPhrase(row, edit, inputs) != null && !protected(row, edit)
                        ) add(edit)
                    }
                    numericPayloadBeforeEnergy.findAll(text).forEach { match ->
                        val payload = match.groups[1]!!
                        if (match.groupValues[2].all(AiPurifySourceEvidence::numericAlias) &&
                            payload.value.count { mixedMark(it) || it in "[](){}〾〞" } >= 4 && isCodedSpan(payload.value)
                        ) {
                            val edit = AiPurifyEdit(row.id, payload.range.first, payload.value, "", "noise")
                            if (!protected(row, edit, mixed = true)) add(edit)
                        }
                    }
                    numericPayloadAfterInterjection.find(text)?.groups?.get(1)?.let { payload ->
                        val han = payload.value.filter(::isHan)
                        val aliases = han.count { c -> AiPurifySourceEvidence.numericAlias(c) ||
                            c in distributorDigitVariants || c in groupNumberHomophones }
                        if (enclosed.findAll(payload.value).take(2).count() == 2 &&
                            romanDigits.containsMatchIn(payload.value) && aliases >= 5 && aliases * 3 >= han.length * 2
                        ) {
                            val edit = AiPurifyEdit(row.id, payload.range.first, payload.value, "", "noise")
                            if (!protected(row, edit, mixed = true)) add(edit)
                        }
                    }
                    quotedGroupBeforeInterjection.find(text)?.groups?.get(1)?.let { code ->
                        if (bracketedNumeral.containsMatchIn(code.value) &&
                            AiPurifySourceEvidence.numericHomophones(code.value)
                        ) add(AiPurifyEdit(row.id, code.range.first, code.value, "", "noise"))
                    }
                    silentDialoguePromotion(row)?.let(::add)
                    exceptionClausePromotion(row)?.let(::add)
                    groupBeforeReportedSubject(row, inputs)?.let(::add)
                    val beforeSpace = text.takeWhile { !it.isWhitespace() }
                    if (beforeSpace.length < text.length && isHan(text.substring(beforeSpace.length).trimStart().firstOrNull()) &&
                        isGroupChatPayload(beforeSpace) && beforeSpace.count(::mixedMark) >= 2
                    ) add(AiPurifyEdit(row.id, 0, beforeSpace, "", "noise"))
                    disguisedChatCode.find(text)?.groups?.get(1)?.let { match ->
                        val code = match.value.drop(2)
                        if (code.count(AiPurifySourceEvidence::numericAlias) >= 6 &&
                            code.count { isHan(it) && !AiPurifySourceEvidence.numericAlias(it) } <= 2 &&
                            (pinyinNumber.containsMatchIn(code) || code.any { it.isDigit() || mixedMark(it) })
                        ) {
                            add(AiPurifyEdit(row.id, match.range.first, match.value, "", "noise"))
                        }
                    }
                }
                punctuatedRelease.findAll(text).forEach { match ->
                    val before = text.getOrNull(match.range.first - 1) ?: return@forEach
                    val after = text.substring(match.range.last + 1)
                    val bridge = after.firstOrNull()?.let { "$before$it" }.orEmpty()
                    if (bridge in fixedWordBridges || isHan(before) && after.startsWith("、$before")) {
                        val edit = AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
                        if (!protected(row, edit, mixed = true)) add(edit)
                    }
                }
                if (rowDrafts.any { edit -> edit.start == 0 && markedPromotionPayload(edit.old) }) {
                    encodedGroupTail.find(text)?.let { tail ->
                        add(AiPurifyEdit(row.id, tail.range.first, tail.value, "", "noise"))
                    }
                }
                if (dense) {
                    addAll(denseFigureEdits(row, inputs, rowDrafts, figures))
                    addAll(pinyinFigures(row, figures))
                    if (figures.count { markedNumeral.matches(it.value) } >= 4) {
                        interruptedSpeechGesture.findAll(text).forEach { gesture ->
                            (1..2).mapNotNull { gesture.groups[it] }.forEach { number ->
                                val edit = AiPurifyEdit(row.id, number.range.first, number.value, "", "noise")
                                if (!protected(row, edit)) add(edit)
                            }
                        }
                    }
                    strayPinyinTail.find(text)?.takeIf { tail ->
                        tail.range.last == text.lastIndex && text.getOrNull(tail.range.first - 1) in "。！？”」".toList()
                    }?.let { tail -> add(AiPurifyEdit(row.id, tail.range.first, tail.value, "", "noise")) }
                }
                // A numeric trail can disambiguate a single ordinary numeral inside a word or predicate.
                if (row.wholeParagraph && figures.map { it.value }.distinct().size >= 6) {
                    if ('〇' in text || dense) interruptedGesture.findAll(text).forEach { gesture ->
                        val number = gesture.groups[2]!!
                        add(AiPurifyEdit(row.id, number.range.first, number.value, "", "noise"))
                    }
                    if (dense && figures.count { markedNumeral.matches(it.value) } >= 4) {
                        interruptedPosition.findAll(text).forEach { position ->
                            val number = position.groups[1] ?: position.groups[2]!!
                            add(AiPurifyEdit(row.id, number.range.first, number.value, "", "noise"))
                        }
                    }
                }
                addAll(scatteredNumberEdits(row, rowDrafts))
                addAll(boundGroupInvite(row))
                if (text.count(::mixedMark) >= 2 || romanDigits.containsMatchIn(text) || codedGroup.containsMatchIn(text) ||
                    distributorStamp.containsMatchIn(text) ||
                    markedNumeral.containsMatchIn(text) && text.any { it in "群帬裠峮羣逡囷" }
                ) {
                    val bridges = lexicalBridgePatterns.asSequence().flatMap { it.findAll(text) } +
                        trailingGroupName.findAll(text)
                    bridges.forEach { match ->
                        val payload = match.groups[1] ?: return@forEach
                        val word = text.getOrNull(payload.range.first - 1)?.let { letter ->
                            text.getOrNull(payload.range.last + 1)?.let { following -> "$letter$following" }
                        }
                        val repeated = word != null && word in text.substring(payload.range.last + 2)
                            .take(16) && payload.value.any { it.isAsciiLetter() } && payload.value.any(::mixedMark)
                        val hasProse = payload.value.windowed(4).any { part ->
                            part.all { isHan(it) && !AiPurifySourceEvidence.numericAlias(it) }
                        }
                        val groupDigits = codedGroup.find(payload.value)?.range?.last == payload.value.lastIndex &&
                            payload.value.count { AiPurifySourceEvidence.numericAlias(it) || it in distributorDigitVariants } >= 7 &&
                            (bracketedNumeral.containsMatchIn(payload.value) || markedNumeral.containsMatchIn(payload.value))
                        val digitTrail = payload.value.last() in "群帬裠峮羣逡囷" &&
                            enclosed.findAll(payload.value).take(2).count() == 2 &&
                            payload.value.count { AiPurifySourceEvidence.numericAlias(it) || it in distributorDigitVariants } >= 7 &&
                            payload.value.count { it.isAsciiLetter() } <= 1 &&
                            payload.value.all { isHan(it) || it.isAsciiLetter() || markedNumeral.matches(it.toString()) }
                        val leadingGroup = payload.value.length >= 8 && payload.value.first() in "群帬裠峮羣逡囷" &&
                            enclosed.containsMatchIn(payload.value) &&
                            payload.value.drop(1).all { AiPurifySourceEvidence.numericAlias(it) ||
                                it in distributorDigitVariants || markedNumeral.matches(it.toString()) }
                        val trimmed = if ('〹' in payload.value && '〻' in payload.value) payload.value.trim() else ""
                        val spacedGroup = trimmed.startsWith('〔') &&
                            trimmed.getOrNull(1) in "群帬裠裙峮羣".toList() &&
                            trimmed.count { it in "〹〻" } >= 2 &&
                            trimmed.count(AiPurifySourceEvidence::numericAlias) >= 7
                        val romanGroup = payload.value.last() in "群帬裠峮羣逡囷" && romanDigits.containsMatchIn(payload.value) &&
                            (markedNumeral.containsMatchIn(payload.value) || pinyinNumber.containsMatchIn(payload.value)) &&
                            payload.value.count { AiPurifySourceEvidence.numericAlias(it) || it in distributorDigitVariants } >= 5 &&
                            pinyinNumber.replace(romanDigits.replace(payload.value, ""), "")
                                .all { isHan(it) || markedNumeral.matches(it.toString()) }
                        val coded = verifiedDistributorCode(payload.value) || !hasProse &&
                            (markedPromotionPayload(payload.value) || isGroupChatPayload(payload.value) ||
                            groupDigits || romanGroup || digitTrail || spacedGroup || leadingGroup ||
                            AiPurifySourceEvidence.numericHomophones(payload.value) &&
                            (payload.value.count(::mixedMark) >= 2 || repeated ||
                                romanDigits.containsMatchIn(payload.value) && payload.value.last() in "群帬裠峮羣"))
                        if (coded) {
                            val edit = if (spacedGroup) {
                                AiPurifyEdit(row.id, payload.range.first + payload.value.indexOf(trimmed), trimmed, "", "noise")
                            } else AiPurifyEdit(row.id, payload.range.first, payload.value, "", "noise")
                            if (!protected(row, edit, mixed = true)) add(edit)
                        }
                    }
                }
                codedChatMarker.findAll(text).forEach { marker ->
                    val end = marker.range.last + 1
                    if (!isHan(text.getOrNull(end))) return@forEach
                    val start = (marker.range.first - 5 downTo (marker.range.first - 25).coerceAtLeast(1))
                        .firstOrNull { from ->
                            val payload = text.substring(from, end)
                            text.substring(from - 1, from) + text[end] in strongPairs &&
                                payload.count(::mixedMark) >= 2 && AiPurifySourceEvidence.numericHomophones(payload)
                        } ?: return@forEach
                    val payload = text.substring(start, end)
                    val edit = AiPurifyEdit(row.id, start, payload, "", "noise")
                    if (!protected(row, edit, mixed = true)) add(edit)
                }
                for (edit in rowDrafts) {
                    if (edit.type != "noise" || edit.new.isNotEmpty() || edit.old.length < 6) continue
                    val left = text.substring(0, edit.start)
                    val right = text.substring(edit.end)
                    val extension = groupChatEnd.find(right)?.value.orEmpty()
                    if (extension.isNotEmpty() && edit.old.last() in "群峮羣" &&
                        left.takeLast(1) + right.drop(extension.length).take(1) in strongPairs &&
                        edit.old.count(::mixedMark) >= 2
                    ) add(edit.copy(old = edit.old + extension))
                    val marks = edit.old.count(::mixedMark)
                    val previous = left.lastOrNull()?.takeIf { it in "中仲肿腫收搜蒐" }
                    val opening = (edit.start - 3).coerceAtLeast(0)
                    val markedOpening = codedPromotionOpening.find(text.substring(opening, edit.end))?.takeIf {
                        opening + it.range.first < edit.start && opening + it.range.last >= edit.start && marks >= 4
                    }
                    val withPrefix = if (markedOpening != null) {
                        val start = opening + markedOpening.range.first
                        edit.copy(start = start, old = text.substring(start, edit.end))
                    } else if (previous != null && markedPromotionPayload(previous + edit.old) &&
                        !encodedPromotion.containsMatchIn(edit.old)
                    ) edit.copy(start = edit.start - 1, old = previous + edit.old) else edit
                    if ((markedOpening != null || markedPromotionPayload(withPrefix.old)) &&
                        quoteDefect(text.removeRange(withPrefix.start, withPrefix.end)) <= quoteDefect(text)
                    ) {
                        add(withPrefix)
                    }
                    if (marks >= 2 && AiPurifySourceEvidence.numericHomophones(edit.old) &&
                        right.getOrNull(0) in "群裙裠帬峮羣".toList() && right.getOrNull(1) in "扑奔冲跑走".toList()
                    ) add(edit.copy(old = edit.old + right.first()))
                    val pronounSpan = marks >= 4 && repeatedCodedPronoun.containsMatchIn(left) && right.startsWith('俩')
                val consent = maskedPromotion.containsMatchIn(edit.old.filter(::isHan)) ||
                        codedGroup.containsMatchIn(edit.old) || matchesWatermarkAffix(edit.old) ||
                        pronounSpan
                    val consistent = marks >= 3 && consent && edit.old.none { it in "。！？；" } ||
                        marks >= 1 && codedGroup.containsMatchIn(edit.old) && latinFragment.find(edit.old)?.range?.first == 0 &&
                        right.take(2).let { term ->
                            term.length == 2 && term.all(::isHan) && left.contains(term) && right.drop(2).contains(term)
                        } ||
                        marks >= 4 && repairsLeadingQuotePollution(row, edit) &&
                        edit.old.count { it.isAsciiLetter() } >= 3
                    val explicitGroup = verifiedNumericGroupPayload(edit.old)
                    val verified = verifiedDistributorCode(edit.old) || explicitGroup
                    val proven = (verified || consistent || AiPurifySourceEvidence.numericHomophones(edit.old) && marks >= 2) &&
                        (pronounSpan || !ordinaryProseRun.containsMatchIn(edit.old) || AiPurifySourceEvidence.numericHomophones(edit.old)) &&
                        (explicitGroup || isHan(left.trimEnd().lastOrNull()) || left.trimEnd().lastOrNull() in "“「".toList()) &&
                        (isHan(right.trimStart().firstOrNull()) || right.trimStart().firstOrNull() in "，,。！？“”".toList()) &&
                        (!explicitGroup || !protected(row, edit, mixed = true)) &&
                        quoteDefect(text.removeRange(edit.start, edit.end)) <= quoteDefect(text)
                    if (proven) add(edit)
                }
            }
        }
        val wording = (AiPurifySourceEvidence.groundedWording(inputs, wordingById) +
            completedNames(inputs) + roomOwnerNames(inputs)).filterNot { edit ->
            rows[edit.id]?.let { protected(it, edit) } != false
        }
        val draftsBySource = modelRules.groupBy { it.id }
        val stampedDrafts = inputs.flatMap { row ->
            if (!row.wholeParagraph || !disguisedDistributorStamp.containsMatchIn(row.input)) emptyList()
            else draftsBySource[row.id].orEmpty().mapNotNull { completeStampedDraft(row, it) }
        }
        val verifiedGroupDrafts = modelRules.mapNotNull { draft ->
            rows[draft.id]?.let { row ->
                groupBeforeRepeatedProse(row, draft) ?: groupInsideAttestedName(row, draft, inputs)
            }
        }
        val completePromotions = inputs.flatMap { row ->
            if (!row.wholeParagraph) return@flatMap emptyList()
            compactCodeWithPromotion.findAll(row.input).mapNotNull { match ->
                val figures = match.groups[1]!!.value
                val after = row.input.getOrNull(match.range.last + 1) ?: return@mapNotNull null
                if (figures.count(::mixedMark) < 4 || !isHan(after) || AiPurifySourceEvidence.numericAlias(after)) {
                    return@mapNotNull null
                }
                AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
                    .takeUnless { protected(row, it, mixed = true) }
            }.toList()
        } + stampedDrafts + verifiedGroupDrafts + inputs.mapNotNull(::scenePromotion) + inputs.mapNotNull(::dialoguePromotion) +
            inputs.mapNotNull(::interruptedTitleCode) +
            inputs.flatMap(::distributorPromotions) +
            drafts.filter { edit -> rows[edit.id]?.let { verifiesEncodedPromotion(it, edit) } == true }
        val codedProse = wording.filter { it.type == "noise" && it.new.isEmpty() }.groupBy { it.id }
        val corroborated = drafts.filter { edit ->
            val row = rows.getValue(edit.id)
            codedProse[edit.id].orEmpty().size >= 3 && !protected(row, edit) &&
                independentlyVerifiedNoise(row, edit, inputs) ||
                (confirmsInterruptedRepeatedPhrase(row, edit, inputs) || confirmsInterruptedLatinGroup(row, edit)) &&
                !protected(row, edit, mixed = true)
        }
        val combined = ((AiPurifySourceEvidence.collect(inputs) + exact + wording + proofFooters + corroborated)
            .filterNot { edit -> completePromotions.any(edit::overlaps) } + completePromotions).distinct()
        val widest = combined.filterNot { edit ->
            edit.new.isEmpty() && combined.any { other ->
                edit.id == other.id && other.start <= edit.start &&
                    other.end >= edit.end && other.old.length > edit.old.length
            }
        }
        return nonOverlapping(widest)
    }

    private fun groupBeforeRepeatedProse(row: AiPurifyInput, draft: AiPurifyRuleCandidate): AiPurifyEdit? {
        if (!row.wholeParagraph || draft.type !in setOf("noise", "ad")) return null
        val code = draft.old?.takeIf { it.length in 11..36 && it.first() in "踆逡峮羣麇帬裠" } ?: return null
        val repeated = draft.new?.takeIf { it.length in 3..28 && isHan(it.first()) } ?: return null
        if (code.any { it in "，,。！？“”「」『』" } || code.none { it.isAsciiLetter() } ||
            enclosed.findAll(code).take(2).count() < 2 || code.count(::canBeDistributorDigit) < 5 ||
            code.drop(1).count { isHan(it) && !canBeDistributorDigit(it) && it !in '〡'..'〩' } > 1
        ) return null
        val start = row.input.indexOf(code)
        if (start <= 0 || !isHan(row.input[start - 1]) || row.input.indexOf(code, start + 1) >= 0) return null
        val end = start + code.length
        val next = row.input.substring(end)
        if (!isHan(next.firstOrNull()) || !(next.startsWith(repeated) || next.startsWith(repeated, 1))) return null
        val edit = AiPurifyEdit(row.id, start, code, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) ||
            quoteDefect(row.input.removeRange(start, end)) > quoteDefect(row.input) }
    }

    private fun groupInsideAttestedName(
        row: AiPurifyInput,
        draft: AiPurifyRuleCandidate,
        inputs: List<AiPurifyInput>,
    ): AiPurifyEdit? {
        if (!row.wholeParagraph || draft.type !in setOf("ad", "noise")) return null
        val old = draft.old ?: return null
        val name = draft.new?.takeIf { it.length in 2..6 && it.all(::isHan) } ?: return null
        val start = row.input.indexOfFirst { !it.isWhitespace() }
        if (start < 0 || !row.input.startsWith(old, start)) return null
        val left = old.commonPrefixWith(name).length
        val right = old.commonSuffixWith(name).length
        if (left == 0 || right == 0 || left + right != name.length || old.length - name.length !in 8..32) return null
        val code = old.substring(left, old.length - right)
        if (!markedNumeral.containsMatchIn(code.take(1)) || code.last() !in "逡踆麇峮羣囷帬裠" ||
            code.none { it in "?？;；:：/#" } || code.any { it in "，,。！“”「」『』" }
        ) return null
        val digits = code.dropLast(1).filter(::isHan)
        if (digits.count(::canBeDistributorDigit) < 5 ||
            digits.any { !canBeDistributorDigit(it) && it !in "氵亻丨" } ||
            inputs.asSequence().filter { it.id != row.id && it.input.trimStart().startsWith(name) }.take(3).count() != 3
        ) return null
        val edit = AiPurifyEdit(row.id, start + left, code, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun completeStampedDraft(row: AiPurifyInput, rule: AiPurifyRuleCandidate): AiPurifyEdit? {
        if (rule.type !in setOf("noise", "ad")) return null
        val anchor = rule.old?.takeIf { it.length in 8..68 } ?: return null
        val new = rule.new ?: return null
        val anchorStart = row.input.indexOf(anchor)
        if (anchorStart < 0 || row.input.indexOf(anchor, anchorStart + 1) >= 0) return null
        fun numericAlias(char: Char): Boolean = char.isDigit() || AiPurifySourceEvidence.numericAlias(char) ||
            AiPurifyBookWatermarks.isObfuscatedDigit(char) || char in distributorDigitVariants ||
            char in groupNumberHomophones || char in '〡'..'〩' || char in "〸〹〺" || markedNumeral.matches(char.toString())

        val start = if (new.isEmpty() && !disguisedDistributorStamp.containsMatchIn(anchor)) {
            val windowStart = (anchorStart - 12).coerceAtLeast(0)
            val previous = row.input.substring(windowStart, anchorStart)
            disguisedDistributorStamp.findAll(previous).lastOrNull()?.takeIf { stamp ->
                val gap = previous.substring(stamp.range.last + 1)
                gap.length <= 4 && gap.all { it.isWhitespace() || numericAlias(it) }
            }?.let { windowStart + it.range.first } ?: anchorStart
        } else anchorStart
        val old = row.input.substring(start, anchorStart + anchor.length)
        if (old.length !in 12..68 || deletedRanges(old, new).isNullOrEmpty()) return null
        val stamp = disguisedDistributorStamp.findAll(old).singleOrNull() ?: return null
        val prefix = old.commonPrefixWith(new).length
        val suffix = old.drop(prefix).commonSuffixWith(new.drop(prefix)).length
        val candidateStart = if (prefix in 1..3 && old.first() in "熘泀遴邻" && row.input.getOrNull(start - 1) == '在') {
            0
        } else {
            minOf(prefix, stamp.range.first)
        }
        val stampEnd = stamp.range.last + 1
        val candidateEnd = maxOf(old.length - suffix, stampEnd)
        val from = candidateStart + old.substring(candidateStart, stamp.range.first)
            .takeWhile { it.isWhitespace() || it == '…' }.length
        val end = candidateEnd - old.substring(stampEnd, candidateEnd)
            .takeLastWhile { it.isWhitespace() || it == '…' }.length
        val span = old.substring(from, end)
        val digits = span.removeRange((stamp.range.first - from)..(stamp.range.last - from))
        val marks = digits.count { mixedMark(it) || it in "〳〴〵〸〹〺" }
        if (span.length !in 10..40 || digits.any { it in "。！？；“”「」" } || digits.count(::numericAlias) < 6 ||
            digits.any { isHan(it) && !numericAlias(it) && it !in "亻衤丨氵〳〴〵" } ||
            marks == 0 || digits.none { it.isAsciiLetter() } && marks < 3
        ) return null
        val edit = AiPurifyEdit(row.id, start + from, span, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) ||
            quoteDefect(row.input.removeRange(it.start, it.end)) > quoteDefect(row.input) }
    }

    private fun confirmsInterruptedRepeatedPhrase(
        row: AiPurifyInput,
        edit: AiPurifyEdit,
        inputs: List<AiPurifyInput>,
    ): Boolean {
        val span = edit.old
        if (!row.wholeParagraph || edit.type != "noise" || edit.new.isNotEmpty() || span.length !in 10..35 ||
            span.any { it in "。！？；“”「」" } || span.count(AiPurifySourceEvidence::numericAlias) < 4 ||
            span.count { it in "(（[［" } <= span.count { it in ")）]］" } ||
            span.none { it.isAsciiLetter() } || span.none { it in "*+%&|#@" }
        ) return false
        val left = row.input.take(edit.start).takeLast(3).takeLastWhile(::isHan)
        val right = row.input.drop(edit.end).take(3).takeWhile(::isHan)
        return (1..left.length).any { before ->
            (1..right.length).any { after ->
                before + after >= 4 && (left.takeLast(before) + right.take(after)).let { joined ->
                    inputs.asSequence().filter { it.id != row.id && joined in it.input }.take(2).count() == 2
                }
            }
        }
    }

    private fun confirmsInterruptedLatinGroup(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        val code = edit.old
        if (!row.wholeParagraph || edit.type != "noise" || edit.new.isNotEmpty() || code.length !in 12..40 ||
            code.any { it in "。！？；“”」』" } || !interruptedLatinGroupSuffix.containsMatchIn(code) ||
            bracketedNumeral.findAll(code).take(2).count() != 2 || romanDigits.findAll(code).take(2).count() != 2
        ) return false
        return isHan(row.input.getOrNull(edit.start - 1)) && isHan(row.input.getOrNull(edit.end))
    }

    private fun interruptedTitleCode(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph || !row.input.startsWith('第')) return null
        groupBeforeChapterNumber.find(row.input)?.let { match ->
            val span = match.groups[1]!!
            val digits = match.groupValues[2]
            fun aliasedDigit(char: Char) = char !in hanNumerals && !char.isDigit()
            if (digits.all(::canBeDistributorDigit) && digits.count(::aliasedDigit) >= 5 &&
                aliasedDigit(digits.last())
            ) return AiPurifyEdit(row.id, span.range.first, span.value, "", "noise")
        }
        val match = interruptedTitleNumber.find(row.input)?.groups?.get(1) ?: return null
        val markedGroup = match.value.last() in "羣峮麇帬裠裙" && enclosed.containsMatchIn(match.value) &&
            pinyinNumber.containsMatchIn(match.value) &&
            match.value.count { AiPurifySourceEvidence.numericAlias(it) || AiPurifyBookWatermarks.isObfuscatedDigit(it) } >= 5
        if (match.value.first().let { it.isDigit() || it in hanNumerals } ||
            !markedGroup && (!isCodedSpan(match.value) || match.value.count(::mixedMark) < 3)
        ) return null
        return AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
    }

    private fun codedFooter(row: AiPurifyInput, dense: Boolean): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val text = row.input
        if (dense) {
            markedDigitWithBacktick.find(text)?.let { mark ->
                return AiPurifyEdit(row.id, mark.range.first, mark.value, "", "noise")
            }
            val numeric = numberedQuoteFooter.find(text)
            if (numeric != null && numeric.value.count(Char::isDigit) >= 4 && numeric.value.count(::mixedMark) >= 3 &&
                quoteDefect(text.substring(0, numeric.range.first)) == 0
            ) return AiPurifyEdit(row.id, numeric.range.first, numeric.value, "", "noise")
            val footer = pinyinFooter.find(text)
            if (footer != null && enclosed.containsMatchIn(footer.value) && footer.value.count(::mixedMark) >= 3 &&
                quoteDefect(text.substring(0, footer.range.first)) <= quoteDefect(text)
            ) return AiPurifyEdit(row.id, footer.range.first, footer.value, "", "noise")
        }
        val trailingGroup = groupCodeAtEnd.find(text)?.groups?.get(1)
        if (trailingGroup != null && trailingGroup.value.count(AiPurifySourceEvidence::numericAlias) >= 5 &&
            !ordinaryProseRun.containsMatchIn(trailingGroup.value) &&
            (trailingGroup.value.count { mixedMark(it) || it.isDigit() } >= 3 || isNumberedGroupFooter(trailingGroup.value))
        ) {
            val payload = trailingGroup.value.trimStart()
            return AiPurifyEdit(row.id, text.length - payload.length, payload, "", "noise")
        }
        val endings = if (dense) "”」』。！？、，,：:" else "”」』。！？"
        val limit = (text.length - 40).coerceAtLeast(1)
        for (start in limit until text.length - 1) {
            if (text[start - 1] !in endings) continue
            val tail = text.substring(start).trimStart()
            val afterQuote = dense && text[start - 1] in "”」』" &&
                tail.firstOrNull()?.let { it.isDigit() || enclosed.matches(it.toString()) } == true
            val denseNumericTail = dense && text[start - 1] in "。！？" &&
                enclosed.matchAt(tail, 0) != null && enclosed.findAll(tail).take(2).count() == 2
            val densePinyinTail = dense && text[start - 1] in "。！？" &&
                pinyinNumber.matchAt(tail, 0) != null && tail.any { it in hanNumerals } && tail.count(::mixedMark) >= 2
            val brokenQuoteInNumericTail = dense && text[start - 1] in "，," &&
                enclosed.matchAt(tail, 0) != null && enclosed.findAll(tail).take(2).count() == 2 &&
                '“' in tail && '"' in tail && '”' !in tail && pinyinNumber.findAll(tail).take(2).count() == 2 &&
                tail.count(::mixedMark) >= 3 && quoteDefect(text.take(start)) == 0
            val withoutPinyin = if (afterQuote || denseNumericTail || densePinyinTail || brokenQuoteInNumericTail) {
                pinyinNumber.replace(tail, "")
            } else tail
            val code = if (brokenQuoteInNumericTail) withoutPinyin.replace("“", "") else withoutPinyin
            if (tail.length !in 2..36 || tail.count(::mixedMark) < 2 ||
                tail.none { markedNumeral.matches(it.toString()) || it in soundLikeNumber || densePinyinTail && it in hanNumerals } ||
                code.any { isHan(it) && it !in (soundLikeNumber + hanNumerals + "々") || it.isAsciiLetter() ||
                    it.isWhitespace() || it in "—─━“”「」『』。" || !afterQuote && it in "！？" }
            ) continue
            return AiPurifyEdit(row.id, text.length - tail.length, tail, "", "noise")
        }
        return null
    }

    private fun isNumberedGroupFooter(text: String): Boolean =
        bracketedNumeral.matchAt(text, 0) != null && enclosed.containsMatchIn(text) &&
            pinyinNumber.containsMatchIn(text) && text.count(AiPurifySourceEvidence::numericAlias) >= 5

    private fun confirmedQuotedTail(row: AiPurifyInput, inputs: List<AiPurifyInput>): AiPurifyEdit? {
        val text = row.input
        val colon = completedQuoteColon.find(text)
        val digit = markedQuoteEnding.find(text)
        if (colon == null && digit == null) return null
        if (quoteDefect(text) != 0 || text.none { it in "“「『" }) return null
        val following = inputs.firstOrNull { it.id == row.id + 1 }?.input?.trim() ?: return null
        val tail = when {
            colon != null && reactionAfterQuote.containsMatchIn(following) -> colon
            digit != null && following.length >= 2 && ellipsisLine.matches(following.dropLast(1)) &&
                AiPurifySourceEvidence.numericAlias(following.last()) -> digit
            else -> return null
        }
        return AiPurifyEdit(row.id, tail.range.first, tail.value, "", "noise")
    }

    private fun confirmedVerseTail(row: AiPurifyInput, inputs: List<AiPurifyInput>): AiPurifyEdit? {
        val line = verseLine.matchEntire(row.input) ?: return null
        val text = line.groupValues[2]
        if (text.length != line.groupValues[1].length + 1 ||
            !AiPurifyBookWatermarks.isObfuscatedDigit(text.last())
        ) return null
        val prior = inputs.firstOrNull { it.id == row.id - 1 }?.input ?: return null
        if (!markedVerseLead.containsMatchIn(prior)) return null
        val following = inputs.firstOrNull { it.id == row.id + 1 }?.input ?: return null
        val tail = trailingWatermark.find(following) ?: return null
        val pair = verseLine.matchEntire(following.substring(0, tail.range.first)) ?: return null
        if ((1..2).any { pair.groupValues[it].length != line.groupValues[1].length }) return null
        val offset = line.groups[2]!!.range.last
        return AiPurifyEdit(row.id, offset, text.takeLast(1), "", "noise")
    }

    private fun confirmedPlainDialoguePrefix(row: AiPurifyInput, rows: Map<Int, AiPurifyInput>): AiPurifyEdit? {
        val digit = plainDigitBeforeDialogue.find(row.input)?.groups?.get(1) ?: return null
        fun markedQuote(offset: Int): Boolean {
            val text = rows[row.id + offset]?.input?.trimStart().orEmpty()
            return text.length >= 2 && text[1] in "“「『" && markedNumeral.matches(text.take(1))
        }
        val preceding = rows[row.id - 2]?.input?.trimStart()?.firstOrNull()
        val stampedPair = markedQuote(-1) && preceding in "壹贰貳叁參肆伍陆陸柒捌玖".toList()
        val continuesCode = markedQuote(1) && hasMarkedParagraphCluster(row, rows, -4..-1) &&
            hasMarkedParagraphCluster(row, rows, 1..4)
        if ((!stampedPair && !continuesCode) || quoteDefect(row.input) != 0) return null
        val edit = AiPurifyEdit(row.id, digit.range.first, digit.value, "", "noise")
        return edit.takeUnless { protected(row, it) }
    }

    private fun confirmedDigitAfterMarkedParagraphs(row: AiPurifyInput, rows: Map<Int, AiPurifyInput>): AiPurifyEdit? {
        val digit = (digitBeforeObservation.find(row.input) ?: codedSpeakerTitle.find(row.input))
            ?.groups?.get(1) ?: return null
        if (!markedNumeral.matches(digit.value) && !AiPurifySourceEvidence.numericAlias(digit.value.single())) return null
        if (!hasMarkedParagraphCluster(row, rows, -4..-1)) return null
        val edit = AiPurifyEdit(row.id, digit.range.first, digit.value, "", "noise")
        return edit.takeUnless { protected(row, it) }
    }

    private fun confirmedSceneTransitionPrefix(row: AiPurifyInput, rows: Map<Int, AiPurifyInput>): AiPurifyEdit? {
        val mark = digitBeforeSceneTransition.find(row.input)?.groups?.get(1) ?: return null
        val figure = mark.value.single()
        val previous = rows[row.id - 1]?.input.orEmpty()
        val divider = previous.dropWhile { markedNumeral.matches(it.toString()) }.trim()
        if (divider.length < 4 || divider.any { it !in "—─━" } ||
            !(AiPurifySourceEvidence.numericAlias(figure) || AiPurifyBookWatermarks.isObfuscatedDigit(figure)) ||
            !hasMarkedParagraphCluster(row, rows, -2..2)
        ) return null
        val edit = AiPurifyEdit(row.id, mark.range.first, mark.value, "", "noise")
        return edit.takeUnless { protected(row, it) }
    }

    private fun verifiedChapterCaptionPrefix(row: AiPurifyInput, code: AiPurifyEdit): Boolean {
        val prefix = chapterCaptionPrefix.find(row.input) ?: return false
        return prefix.range.last + 1 == code.start &&
            distributorCodeStamp.findAll(code.old).any { it.range.last == code.old.lastIndex } &&
            row.input.substring(code.end).trimStart().let { it.length >= 2 && isHan(it.firstOrNull()) }
    }

    private fun inlineHeadingCode(row: AiPurifyInput, inputs: List<AiPurifyInput>): AiPurifyEdit? {
        val signed = teachingTitleCode.find(row.input)?.groups?.get(1)
        if (signed != null) {
            val body = signed.value.removeSuffix("灵盟")
            if (body.filter(::isHan).all(::canBeDistributorDigit) && markedNumeral.findAll(body).take(2).count() == 2) {
                return AiPurifyEdit(row.id, signed.range.first, signed.value, "", "noise")
            }
        }
        val start = inlineHeadingGroup.find(row.input)?.groups?.get(1) ?: return verifiedCaptionGroup(row, inputs)
        val payload = row.input.drop(start.range.last + 1)
        val digits = payload.takeWhile {
            AiPurifySourceEvidence.numericAlias(it) || AiPurifyBookWatermarks.isObfuscatedDigit(it) ||
                it in distributorDigitVariants || it in "栮厁」" || markedNumeral.matches(it.toString())
        }
        if (digits.length !in 7..18 || markedNumeral.findAll(digits).take(2).count() != 2 ||
            !isHan(payload.getOrNull(digits.length)) || payload.length - digits.length < 2
        ) return null
        return AiPurifyEdit(row.id, start.range.first, start.value + digits, "", "noise")
    }

    private fun verifiedCaptionGroup(row: AiPurifyInput, inputs: List<AiPurifyInput>): AiPurifyEdit? {
        val caption = chapterCaptionPrefix.find(row.input) ?: return null
        val label = captionGroupLabel.findAll(row.input, caption.range.last + 1).singleOrNull() ?: return null
        val left = row.input.substring(caption.range.last + 1, label.range.first).lastOrNull()
            ?.takeIf(::isHan) ?: return null
        val digits = label.range.last + 1
        var edge = digits
        var marks = 0
        var explicitDigit = false
        val candidates = mutableListOf<AiPurifyEdit>()
        for ((position, token) in captionGroupDigit.findAll(row.input, digits).take(12).withIndex()) {
            val span = row.input.substring(edge, token.range.first)
            val single = token.value.singleOrNull()
            val marked = single?.let { it.isDigit() || markedNumeral.matches(token.value) } ?: true
            if (span.length > 4 || span.any { it !in "!！?？/／*＊.．+-" } ||
                single != null && !marked && !canBeDistributorDigit(single)
            ) break
            marks += span.length
            explicitDigit = explicitDigit || marked
            edge = token.range.last + 1
            val right = row.input.getOrNull(edge)?.takeIf(::isHan) ?: continue
            if (position >= 7 && marks >= 2 && explicitDigit &&
                inputs.any { it.id != row.id && "$left$right" in it.input }
            ) {
                val start = label.range.first
                candidates.add(AiPurifyEdit(row.id, start, row.input.substring(start, edge), "", "noise"))
            }
        }
        return candidates.singleOrNull()
    }

    private fun confirmedNameAfterCodePrefix(row: AiPurifyInput, rows: Map<Int, AiPurifyInput>): AiPurifyEdit? {
        val match = nameAfterCodePrefix.find(row.input) ?: return null
        val alias = match.groupValues[1]
        val name = match.groupValues[2]
        if (!AiPurifyBookWatermarks.isObfuscatedDigit(alias.single()) || !hasMarkedParagraphCluster(row, rows, -4..-1)) return null
        val nearby = (row.id - 6..row.id + 6).mapNotNull(rows::get).filter { it.id != row.id }
        if (nearby.count { name in it.input } < 2 || nearby.any { alias + name in it.input }) return null
        val edit = AiPurifyEdit(row.id, 0, alias, "", "noise")
        return edit.takeUnless { protected(row, it) }
    }

    private fun confirmedGroupCodeBeforeNote(row: AiPurifyInput, rows: Map<Int, AiPurifyInput>): AiPurifyEdit? {
        val match = groupCodeBeforeWrittenNote.find(row.input) ?: return null
        val code = match.groups[1]!!
        val note = match.groupValues[2]
        val aliases = code.value.drop(1).filter(::isHan)
        if (aliases.length < 8 || aliases.any {
                !AiPurifySourceEvidence.numericAlias(it) && !AiPurifyBookWatermarks.isObfuscatedDigit(it) && it != '亿'
            }
        ) return null
        if ((1..3).none { offset -> rows[row.id - offset]?.input?.contains(note) == true }) return null
        val edit = AiPurifyEdit(row.id, 0, code.value, "", "noise")
        return edit.takeUnless { protected(row, it) }
    }

    private fun hasMarkedParagraphCluster(row: AiPurifyInput, rows: Map<Int, AiPurifyInput>, offsets: IntRange): Boolean {
        val leading = offsets.mapNotNull { offset -> rows[row.id + offset]?.input?.firstOrNull() }
        val disguised = leading.count { char ->
            char !in hanNumerals && !markedNumeral.matches(char.toString()) &&
                (AiPurifySourceEvidence.numericAlias(char) || AiPurifyBookWatermarks.isObfuscatedDigit(char))
        }
        val marked = leading.count { markedNumeral.matches(it.toString()) }
        return disguised > 0 && marked > 0 && disguised + marked >= 3
    }

    private fun confirmedVerseLead(
        row: AiPurifyInput,
        rows: Map<Int, AiPurifyInput>,
        inputs: List<AiPurifyInput>,
    ): AiPurifyEdit? {
        val mark = markedVerseLead.find(row.input) ?: return null
        if (!markedNumeral.matches(mark.value.takeLast(1)) ||
            !sightBeforeVerse.containsMatchIn(row.input.take(mark.range.first))
        ) return null
        val verse = rows[row.id + 1] ?: return null
        if (confirmedVerseTail(verse, inputs) == null) return null
        val edit = AiPurifyEdit(row.id, mark.range.last, mark.value.takeLast(1), "", "noise")
        return edit.takeUnless { protected(row, it) }
    }

    private fun appendedDistributorCode(row: AiPurifyInput): AiPurifyEdit? {
        val text = row.input.trimEnd()
        if (text.lastOrNull()?.let { it in "梦夢" } != true) return null
        val stamp = distributorCodeStamp.findAll(text, (text.length - 12).coerceAtLeast(0))
            .lastOrNull()?.takeIf { it.range.last == text.lastIndex }
            ?: return null
        val boundary = text.lastIndexOfAny(charArrayOf('】', '〗', '”', '」', '』', '。', '！', '？'), stamp.range.first - 1)
        if (boundary < 0) return null
        val payload = text.substring(boundary + 1).trimStart()
        if (!verifiedDistributorCode(payload)) return null
        val edit = AiPurifyEdit(row.id, text.length - payload.length, payload, "", "noise")
        return edit.takeIf { !protected(row, it, mixed = true) &&
            quoteDefect(row.input.removeRange(it.start, it.end)) <= quoteDefect(row.input) }
    }

    private fun verifiesEncodedPromotion(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.type != "noise" || edit.new.isNotEmpty() || edit.old.length !in 12..64 ||
            !isHan(row.input.getOrNull(edit.start - 1)) || !isHan(row.input.getOrNull(edit.end))
        ) return false
        val label = encodedPromotion.findAll(edit.old).singleOrNull { it.range.last == edit.old.lastIndex }
            ?: return false
        val code = edit.old.substring(0, label.range.first)
        return code.length >= 8 && code.count { mixedMark(it) || it in "】》〔〕◇◆{}＿" } >= 4 &&
            code.count { it.isDigit() || AiPurifySourceEvidence.numericAlias(it) } >= 5 &&
            code.firstOrNull()?.let { it.isDigit() || enclosed.matches(it.toString()) ||
                AiPurifySourceEvidence.numericAlias(it) } == true &&
            code.none { it in "。！？；，,“”" || isHan(it) && !AiPurifySourceEvidence.numericAlias(it) } &&
            quoteDefect(row.input.removeRange(edit.start, edit.end)) <= quoteDefect(row.input)
    }

    private fun distributorPromotions(row: AiPurifyInput): List<AiPurifyEdit> {
        val text = row.input
        val quoteTailRelease = if (row.wholeParagraph) obfuscatedQuoteTailRelease.find(text)
            ?.takeIf { it.value.count { marker -> marker in "*^&%|_~" } >= 2 }
            ?.let { AiPurifyEdit(row.id, it.range.first, it.value, "", "noise") }
            ?.takeUnless { protected(row, it, mixed = true) } else null
        val releaseHeading = if (row.wholeParagraph) chapterReleaseStamp.find(text)
            ?.takeIf { suffix -> titleLine.find(text)?.let { it.range.last + 1 < suffix.range.first } == true }
            ?.let { AiPurifyEdit(row.id, it.range.first, it.value, "", "noise") } else null
        val beforeDialogue = if (row.wholeParagraph) (beforeQuoteStamp.find(text) ?: insideQuoteStamp.find(text))?.groups?.get(1)
            ?.let { code ->
                val countdown = countdownOpening.find(code.value)?.takeIf {
                    code.range.first == 1 && countdownContinuation.matchAt(text, code.range.last + 1) != null
                }
                val preserved = countdown?.value?.length ?: 0
                AiPurifyEdit(row.id, code.range.first + preserved, code.value.drop(preserved), "", "noise")
            }
            ?.takeIf { verifiedDistributorCode(it.old) && !protected(row, it, mixed = true) }
        else null
        val numberBeforeDialogue = publisherNumberBeforeDialogue(row)
        val stamps = distributorStamp.findAll(text).mapNotNull { stamp ->
            val start = stamp.range.first
            val after = text.substring(stamp.range.last + 1)
            val release = releaseStamp.find(after)
            val numberedStamp = colonDistributorCode(after)
            val trail = after.takeWhile { char ->
                AiPurifySourceEvidence.numericAlias(char) || char in distributorDigitVariants || char in "〺〣〷 #＃{}[]|_·&/\\" ||
                    mixedMark(char) || char.isDigit() || char.isAsciiLetter()
            }.trimEnd()
            val bridge = text.getOrNull(start - 1)?.toString().orEmpty() + trail.takeLast(1)
            val code = if (bridge in fixedWordBridges) trail.dropLast(1).trimEnd() else trail
            val aliases = code.count { AiPurifySourceEvidence.numericAlias(it) || it in distributorDigitVariants ||
                it.isDigit() || markedNumeral.matches(it.toString()) }
            val hasNumberTrail = code.length in 8..32 && aliases >= 7 && code.any { it !in hanNumerals }
            val length = when {
                numberedStamp.isNotEmpty() -> numberedStamp.length
                hasNumberTrail -> code.length
                release != null && (stamp.value.length > 2 || ',' !in release.groupValues[2]) -> release.value.length
                else -> return@mapNotNull null
            }
            val end = stamp.range.last + 1 + length
            val edit = AiPurifyEdit(row.id, start, text.substring(start, end), "", "noise")
            val isMasked = numberedStamp.isNotEmpty() || stamp.value.length > 2 ||
                release?.groupValues?.get(1)?.any { it in "|/^%％\\-" } == true ||
                release?.groupValues?.get(2)?.any { !it.isWhitespace() } == true
            if (!hasNumberTrail && !isMasked || edit.old.length == text.length || protected(row, edit, mixed = true) ||
                quoteDefect(text.removeRange(start, end)) > quoteDefect(text)
            ) return@mapNotNull null
            edit
        }
        val roman = romanAspectStamp.findAll(text).mapNotNull { match ->
            if (!codedGroup.containsMatchIn(match.value) || !isCodedSpan(match.value)) return@mapNotNull null
            val edit = AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
            edit.takeUnless { protected(row, it, mixed = true) }
        }
        val inlineRelease = if (row.wholeParagraph) decoratedInlinePublisherRelease.findAll(text).mapNotNull { match ->
            if (match.value.count { it in "[]{}^|\\_*=#＃@%％" } < 2) return@mapNotNull null
            val edit = AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
            edit.takeUnless { protected(row, it, mixed = true) }
        } else emptySequence()
        val split = if (row.wholeParagraph) splitDistributorGroup.findAll(text).mapNotNull { match ->
            val digits = match.groupValues[1] + match.groupValues[2]
            if (digits.any {
                    !AiPurifySourceEvidence.numericAlias(it) && it !in distributorDigitVariants && it !in "妻鏾"
                } ||
                !isHan(text.take(match.range.first).trimEnd().lastOrNull()) ||
                !isHan(text.drop(match.range.last + 1).trimStart().firstOrNull())
            ) return@mapNotNull null
            val edit = AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
            edit.takeUnless { protected(row, it, mixed = true) }
        } else emptySequence()
        return (stamps + roman + inlineRelease + split + markedChatNumbers(row) + stampedNumberInsideWord(row) +
            listOfNotNull(beforeDialogue, numberBeforeDialogue, releaseHeading, quoteTailRelease)).toList()
    }

    private fun stampedNumberInsideWord(row: AiPurifyInput): Sequence<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptySequence()
        val text = row.input
        fun digit(char: Char) = canBeDistributorDigit(char) || char.isDigit() || char in "OＯ污鏾" ||
            markedNumeral.matches(char.toString())
        return distributorStamp.findAll(text).mapNotNull { stamp ->
            val end = stamp.range.last + 1
            if (!isHan(text.getOrNull(end))) return@mapNotNull null
            val before = text.take(stamp.range.first)
            val run = before.takeLastWhile { digit(it) || it in "IVX+＋（）()亿億 \t　" }.trim()
            val start = before.trimEnd().length - run.length
            if (run.length !in 9..32 || start <= 0 || !joinsWordAcrossPromotion(text, start, end)
            ) return@mapNotNull null
            val roman = romanGroupToken.findAll(run).map { it.value }.toList()
            val unbracketed = bracketedNumeral.replace(run) { it.value.drop(1).dropLast(1) }
            val digits = if (roman.isEmpty()) {
                if (run.none { it in "OＯ" } || !bracketedNumeral.containsMatchIn(run)) return@mapNotNull null
                unbracketed.filterNot(Char::isWhitespace)
            } else {
                if (roman.size < 2 || roman.none { it.length > 1 } || roman.any { it !in romanGroupDigits } ||
                    run.none { it in "+＋" } || run.any { it in "OＯ" } ||
                    !digit(run.first()) || !digit(run.last()) || !markedNumeral.containsMatchIn(run)
                ) return@mapNotNull null
                romanGroupToken.replace(unbracketed, "").filterNot { it.isWhitespace() || it in "+＋" }
            }
            if (digits.length + roman.size !in 8..12 ||
                digits.any { !digit(it) && !(roman.isNotEmpty() && it in "亿億") }
            ) return@mapNotNull null
            val code = AiPurifyEdit(row.id, start, text.substring(start, end), "", "noise")
            code.takeUnless { protected(row, it, mixed = true) }
        }
    }

    private fun publisherNumberBeforeDialogue(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val match = distributorNumberBeforeQuote.find(row.input) ?: return null
        val code = match.groupValues[2]
        val digits = code.filterNot { it in "()（）" }
        if (digits.length !in 8..12 || !bracketedNumeral.containsMatchIn(code) ||
            markedNumeral.findAll(code).take(2).count() < 2 ||
            digits.any { !canBeDistributorDigit(it) && !markedNumeral.matches(it.toString()) }
        ) return null
        val span = match.groups[1]!!
        val edit = AiPurifyEdit(row.id, span.range.first, span.value, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun colonDistributorCode(after: String): String {
        if (after.getOrNull(1) !in listOf(':', '：') || !canBeDistributorDigit(after.first())) return ""
        fun digit(char: Char) = canBeDistributorDigit(char) || markedNumeral.matches(char.toString())
        val code = after.takeWhile { digit(it) || it in ":：}~～#＃[]{}·" }
        return code.takeIf {
            it.length in 10..32 && it.count { char -> char in ":：" } == 1 &&
                it.count { char -> char in "}~～#＃[]{·" } >= 2 && it.count(::digit) in 8..12 &&
                digit(it.last()) && markedNumeral.containsMatchIn(it)
        }.orEmpty()
    }

    private fun markedChatNumbers(row: AiPurifyInput): List<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptyList()
        val text = row.input
        fun isNumber(char: Char) = char.isDigit() || AiPurifySourceEvidence.numericAlias(char) ||
            char in distributorDigitVariants || char in "柳思易武" || markedNumeral.matches(char.toString())
        fun isPayload(char: Char) = char.isWhitespace() || char in "()（）〡〢〣〤〥〦〧〨〩〸〹〺" || isNumber(char)

        val prefix = markedChatPrefix.findAll(text).mapNotNull { label ->
            val end = label.range.last + 1
            val number = text.drop(end).takeWhile(::isPayload).trimEnd()
            if (number.count(::isNumber) !in 8..12 || number.count { it in "〡〢〣〤〥〦〧〨〩〸〹〺" } < 2) {
                return@mapNotNull null
            }
            val edit = AiPurifyEdit(row.id, label.range.first, label.value + number, "", "noise")
            edit.takeIf { isHan(text.getOrNull(it.start - 1)) && isHan(text.getOrNull(it.end)) }
        }
        val suffix = markedChatSuffix.findAll(text).mapNotNull { label ->
            val number = text.take(label.range.first).takeLastWhile(::isPayload).trimStart()
            if (number.count(::isNumber) !in 8..12 || !bracketedNumeral.containsMatchIn(number)) return@mapNotNull null
            val start = label.range.first - number.length
            AiPurifyEdit(row.id, start, number + label.value, "", "noise").takeIf { isHan(text.getOrNull(start - 1)) }
        }
        val brokenQuotes = damagedChatSuffix.findAll(text).mapNotNull { label ->
            val body = text.take(label.range.first).takeLastWhile { canBeDistributorDigit(it) || it in "〘〙『』" }
            val digits = body.filterNot { it in "〘〙『』" }
            val start = label.range.first - body.length
            val end = label.range.last + 1
            if (digits.length !in 9..12 || digits.toSet().size < 6 || quoteDefect(body) < 2 ||
                !isHan(body.firstOrNull()) || !isHan(text.getOrNull(start - 1)) || !isHan(text.getOrNull(end)) ||
                quoteDefect(text.removeRange(start, end)) > quoteDefect(text)
            ) return@mapNotNull null
            AiPurifyEdit(row.id, start, text.substring(start, end), "", "noise")
        }
        return (prefix + suffix + brokenQuotes).filterNot { protected(row, it, mixed = true) }.toList()
    }

    private fun verifiedDistributorCode(span: String): Boolean {
        if (span.length !in 10..35 || span.first().isWhitespace() || span.last().isWhitespace()) return false
        val stamp = distributorCodeStamp.findAll(span).singleOrNull() ?: return false
        if (stamp.range.first != 0 && span.drop(stamp.range.last + 1).any { it !in "，," }) return false
        val code = span.removeRange(stamp.range)
        val han = code.filter(::isHan)
        if (han.length < 5 || han.any {
                !AiPurifySourceEvidence.numericAlias(it) && it !in distributorDigitVariants &&
                    it !in groupNumberHomophones && it !in '〡'..'〩' && it != '污'
            }
        ) return false
        return code.any { it.isAsciiLetter() || mixedMark(it) || it.isDigit() } && code.none { it in "。！？；“「『" }
    }

    private fun leadingDistributorCode(row: AiPurifyInput): AiPurifyEdit? {
        val prefixGroup = leadingGroupNumber.find(row.input)?.groups?.get(1)
        val group = prefixGroup ?: leadingNumberBeforeGroupLabel.find(row.input)?.groups?.get(1)
        if (group != null) {
            val number = if (prefixGroup != null) group.value.drop(1)
            else pinyinNumber.replace(group.value.dropLast(3).lowercase(), "")
            if (number.length in 7..12 && markedNumeral.containsMatchIn(number) && number.all {
                    AiPurifySourceEvidence.numericAlias(it) || AiPurifyBookWatermarks.isObfuscatedDigit(it) ||
                        it in distributorDigitVariants || it in groupNumberHomophones || markedNumeral.matches(it.toString())
                }
            ) {
                val edit = AiPurifyEdit(row.id, group.range.first, group.value, "", "noise")
                if (!protected(row, edit, mixed = true)) return edit
            }
        }
        val signedNumber = signedNumberBeforeIndent.find(row.input)?.groups?.get(1)
        if (signedNumber != null) {
            val stamp = distributorStamp.findAll(signedNumber.value).last()
            val digits = signedNumber.value.take(stamp.range.first)
            val numbers = digits.filterNot { it in "亻(（)）』」]" }
            if (markedNumeral.containsMatchIn(digits) && numbers.length in 8..12 && numbers.all {
                    it.isDigit() || AiPurifySourceEvidence.numericAlias(it) || it in distributorDigitVariants ||
                        it in groupNumberHomophones || markedNumeral.matches(it.toString())
                }
            ) {
                val edit = AiPurifyEdit(row.id, signedNumber.range.first, signedNumber.value, "", "noise")
                if (!protected(row, edit, mixed = true)) return edit
            }
        }
        val signedCode = distributorCodeBeforeIndent.find(row.input)
        if (signedCode != null) {
            val span = signedCode.groups[1]!!
            val payload = signedCode.groupValues[2]
            val digits = payload.filterNot { it.isWhitespace() || it in "（()）" || mixedMark(it) }
            if (digits.length in 8..12 && digits.all { it.isDigit() || canBeDistributorDigit(it) } &&
                payload.any(::mixedMark)
            ) {
                val edit = AiPurifyEdit(row.id, span.range.first, span.value, "", "noise")
                if (!protected(row, edit, mixed = true)) return edit
            }
        }
        val obscured = disguisedStampBeforeIndent.find(row.input)
        if (obscured != null) {
            val body = obscured.groupValues[2]
            val digits = body.filter(::isHan)
            if (body.count { it.isAsciiLetter() } >= 4 && body.any { mixedMark(it) || it in "〯〰" } &&
                digits.length >= 5 && digits.all(::canBeDistributorDigit)
            ) {
                val prefix = obscured.groups[1]!!
                val edit = AiPurifyEdit(row.id, prefix.range.first, prefix.value + body, "", "noise")
                if (!protected(row, edit, mixed = true)) return edit
            }
        }
        val code = leadingDistributorStamp.find(row.input)?.groups?.get(1) ?: return null
        if (!markedNumeral.containsMatchIn(code.value) ||
            romanDigits.findAll(code.value).none { it.range.last == code.value.lastIndex } ||
            !verifiedDistributorCode(code.value)
        ) return null
        val edit = AiPurifyEdit(row.id, code.range.first, code.value, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun verifiedParenthesizedGroupLinks(row: AiPurifyInput): List<AiPurifyEdit> =
        parenthesizedGroupLink.findAll(row.input).mapNotNull { match ->
            val span = match.groups[1]!!
            val body = span.value.removeSuffix("君羊")
            val digits = body.filter(::isHan)
            if (digits.length < 6 || !digits.all(::canBeDistributorDigit) ||
                bracketedNumeral.findAll(body).take(2).count() != 2 ||
                body.none { it.isAsciiLetter() || it == '`' }
            ) return@mapNotNull null
            val edit = AiPurifyEdit(row.id, span.range.first, span.value, "", "noise")
            edit.takeUnless { protected(row, it, mixed = true) }
        }.toList()

    private fun canBeDistributorDigit(char: Char): Boolean =
        AiPurifySourceEvidence.numericAlias(char) || AiPurifyBookWatermarks.isObfuscatedDigit(char) ||
            char in distributorDigitVariants || char in groupNumberHomophones

    private fun verifiedNumericGroupDraft(row: AiPurifyInput, draft: AiPurifyRuleCandidate): List<AiPurifyEdit> {
        if (!row.wholeParagraph || draft.type !in setOf(null, "", "ad", "noise", "n", "a")) return emptyList()
        val old = draft.old?.takeIf { it.length >= 9 && numericGroupLabel.containsMatchIn(it) } ?: return emptyList()
        val new = draft.new ?: return emptyList()
        val at = row.input.indexOf(old)
        if (at < 0 || row.input.indexOf(old, at + 1) >= 0) return emptyList()
        return deletedRanges(old, new).orEmpty().mapNotNull { range ->
            val span = old.substring(range)
            if (!verifiedNumericGroupPayload(span)) return@mapNotNull null
            val edit = AiPurifyEdit(row.id, at + range.first, span, "", "noise")
            edit.takeUnless { protected(row, it, mixed = true) }
        }
    }

    private fun verifiedNumericGroupPayload(span: String): Boolean {
        if (span.length !in 9..38) return false
        if (verifiedRomanGroupNumber(span)) return true
        val label = numericGroupLabel.matchAt(span, 0) ?: return false
        val body = span.substring(label.value.length)
        if (body != body.trim()) return false
        val marked = enclosed.findAll(body).count()
        val brackets = bracketedNumeral.findAll(body).count()
        val syllables = pinyinNumber.findAll(body).count()
        val letters = body.count { it in 'A'..'Z' }
        if (!(marked >= 2 && letters <= 1 || marked >= 1 && letters == 1 ||
                brackets >= 2 && syllables >= 1 && letters == 0)
        ) return false
        val figures = pinyinNumber.replace(bracketedNumeral.replace(body) { it.value.drop(1).dropLast(1) }, "")
        fun digit(char: Char) = canBeDistributorDigit(char) || markedNumeral.matches(char.toString())
        return figures.count(::digit) + syllables in 8..12 &&
            figures.count { canBeDistributorDigit(it) && it !in hanNumerals } >= 5 &&
            figures.all { digit(it) || it.isWhitespace() || it in 'A'..'Z' }
    }

    private fun verifiedRomanGroupNumber(span: String): Boolean {
        if (span.length !in 9..36 || span.first() !in "帬裠峮羣囷麇逡") return false
        val body = span.drop(1)
        val roman = romanGroupToken.findAll(body).map { it.value }.toList()
        if (roman.size < 2 || roman.none { it.length > 1 } || roman.any { it !in romanGroupDigits }) return false
        val other = romanGroupToken.replace(body, "")
        fun digit(char: Char) = canBeDistributorDigit(char) || markedNumeral.matches(char.toString())
        val count = other.count(::digit)
        val separators = "@＠#＃\$＄%％=±+＋^|\\"
        return count >= 6 && count + roman.size in 8..12 && digit(other.first()) && digit(other.last()) &&
            other.any { it in separators } && other.all { digit(it) || it.isWhitespace() || it in separators }
    }

    private fun verifiedGroupLabelBeforeIndent(row: AiPurifyInput): AiPurifyEdit? {
        val span = groupLabelBeforeIndent.find(row.input)?.groups?.get(1) ?: return null
        val body = span.value.removePrefix("君羊")
        val digits = body.filter(::isHan)
        if (digits.length !in 8..12 || !digits.all(::canBeDistributorDigit) || body.none { it in ";；:：" }) return null
        val edit = AiPurifyEdit(row.id, span.range.first, span.value, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun verifiedQuestionTailGroup(row: AiPurifyInput): AiPurifyEdit? {
        val match = questionTailGroupCode.find(row.input) ?: return null
        val body = match.groupValues[1]
        val figures = body.count { canBeDistributorDigit(it) || markedNumeral.matches(it.toString()) }
        if (figures < 6 || body.none(::mixedMark) || body.filter(::isHan).any { !canBeDistributorDigit(it) }) return null
        val start = match.range.first + 1
        val edit = AiPurifyEdit(row.id, start, row.input.substring(start, match.range.last + 1), "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun interruptedTimePromotion(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val code = interruptedTimeClause.find(row.input)?.groups?.get(1) ?: return null
        return verifiedMarkedPromotion(row, code)
    }

    private fun completeMixedNumberGroups(text: String): Sequence<MatchGroup> {
        val inRates = groupInsideRate.findAll(text).mapNotNull { match ->
            match.groups[2]?.takeIf { match.groupValues[1] + match.groupValues[3] in rateWords }
        }
        val beforeAppearance = groupBeforeAppearance.findAll(text).map { it.groups[1]!! }
        fun isCompleteGroup(group: MatchGroup, allowedMarks: String): Boolean {
            val body = if (group.value.first() in "帬裠羣峮囷裙") group.value.drop(1) else group.value.dropLast(1)
            fun numeral(char: Char) = canBeDistributorDigit(char) || markedNumeral.matches(char.toString())
            return enclosed.containsMatchIn(body) && body.count(::numeral) in 8..12 &&
                body.all { numeral(it) || it.isWhitespace() || it in allowedMarks }
        }
        val bracketMarks = "〜～~（）()【】〔〕[]"
        val inToday = groupInsideToday.findAll(text).map { it.groups[1]!! }.filter { group ->
            group.value.count { it in "〫〬}" } >= 2 && isCompleteGroup(group, bracketMarks + "〫〬}")
        }
        return (inRates + beforeAppearance).filter { isCompleteGroup(it, bracketMarks) } + inToday
    }

    private fun verifiedCodeInsideWord(row: AiPurifyInput, inputs: List<AiPurifyInput>): Sequence<AiPurifyEdit> {
        if (!row.wholeParagraph) return emptySequence()
        val searches = searchCodeInsidePlace.findAll(row.input) + searchCodeAfterUncertainty.findAll(row.input) +
            searchCodeInPoliteProhibition.findAll(row.input)
        val searchCodes = searches.mapNotNull { match ->
            val code = match.groups[1]!!
            val digits = code.value.count { char ->
                char.isDigit() || enclosed.matches(char.toString()) ||
                    AiPurifySourceEvidence.numericAlias(char) || AiPurifyBookWatermarks.isObfuscatedDigit(char)
            }
            val ornamentsInProhibition = row.input.getOrNull(code.range.first - 1) == '勿' &&
                code.value.count(::mixedMark) >= 5
            code.takeIf {
                digits >= 6 && (ornamentsInProhibition || enclosed.findAll(it.value).take(2).count() == 2) &&
                    isCodedSpan(it.value)
            }
        }
        val knownWords = codeInsideKnownWord.asSequence().flatMap { it.findAll(row.input) }.mapNotNull { match ->
            val code = match.groups[1] ?: return@mapNotNull null
            val han = code.value.filter(::isHan)
            val numeric = code.value.count { char ->
                AiPurifySourceEvidence.numericAlias(char) || AiPurifyBookWatermarks.isObfuscatedDigit(char) ||
                    char in distributorDigitVariants
            }
            val marked = code.value.count { mixedMark(it) || markedNumeral.matches(it.toString()) || it in "〞〸〹〺" }
            val labeled = maskedPromotion.matchAt(han, 0) != null && marked >= 4 &&
                markedNumeral.containsMatchIn(code.value)
            val stamp = distributorStamp.find(code.value)
            val stamped = stamp != null && romanDigits.containsMatchIn(code.value) &&
                (stamp.range.first == 0 && marked > 0 || stamp.range.last == code.value.lastIndex)
            val markedSignature = code.value.endsWith("〜夢") && '〬' in code.value &&
                pinyinNumber.containsMatchIn(code.value)
            val numericSpan = numeric >= 5 && numeric * 3 >= han.length * 2 &&
                (marked >= 2 || stamped || markedSignature || pinyinNumber.findAll(code.value).take(2).count() == 2)
            val signedDigits = stamp != null && (stamp.range.first == 0 || stamp.range.last == code.value.lastIndex) &&
                (markedNumeral.containsMatchIn(code.value) ||
                    bracketedNumeral.containsMatchIn(code.value) && romanDigits.containsMatchIn(code.value)) &&
                numeric >= 7 && numeric * 3 >= han.length * 2
            val mispairedStamp = stamp?.range?.last == code.value.lastIndex && code.value.first() == '〔' &&
                '」' in code.value && code.value.any { it in 'A'..'Z' } && numeric >= 7 && numeric * 3 >= han.length * 2
            val groupDigits = code.value.first() in "裠帬峮羣囷" && code.value.count { it in "IVX" } >= 2 &&
                (numeric >= 8 || numeric >= 5 && bracketedNumeral.containsMatchIn(code.value)) &&
                han.drop(1).all(::canBeDistributorDigit)
            val ornamentedGroupDigits = code.value.first() in "裠帬峮羣囷" && numeric >= 7 &&
                code.value.count { mixedMark(it) || it in "〄〶〞" } >= 3 && han.drop(1).all(::canBeDistributorDigit)
            val bracketedGroupDigits = bracketedNumeral.matchAt(code.value, 0)?.let { prefix ->
                pinyinNumber.matchAt(code.value, prefix.range.last + 1) != null
            } == true && numeric >= 5 && code.value.last() in "踆裙麇" &&
                romanDigits.containsMatchIn(code.value)
            code.takeIf {
                labeled || numericSpan || signedDigits || mispairedStamp || groupDigits || ornamentedGroupDigits || bracketedGroupDigits
            }
        }
        val connectors = groupInsideNegativeAbility.findAll(row.input).mapNotNull { match ->
            val code = match.groups[1]!!
            code.takeIf {
                enclosed.findAll(it.value).take(2).count() == 2 && it.value.drop(1).all { char ->
                    canBeDistributorDigit(char) || char.isDigit() || char in " ○衤UOIVX()（）" ||
                        enclosed.matches(char.toString())
                }
            }
        }
        val romanGroups = romanGroupBeforeNegation.findAll(row.input)
            .mapNotNull { it.groups[1]?.takeIf { code -> verifiedRomanGroupNumber(code.value) } }
        val beforeMeal = numericGroupBeforeMealClause.find(row.input)?.groups?.get(1)
            ?.takeIf { verifiedNumericGroupPayload(it.value) }
        val beforeAskedPerson = publisherCodeBeforeAskedPerson.findAll(row.input).mapNotNull { match ->
            val code = match.groups[1]!!
            val stamp = distributorNumberStamp.matchAt(code.value, 0) ?: return@mapNotNull null
            val body = code.value.substring(stamp.range.last + 1)
            fun isNumberCharacter(char: Char) = canBeDistributorDigit(char) || char == '泗' ||
                enclosed.matches(char.toString())
            code.takeIf {
                enclosed.containsMatchIn(body) && body.count { mixedMark(it) || it in ">』(（" } >= 3 &&
                    body.count(::isNumberCharacter) >= 8 &&
                    body.all { isNumberCharacter(it) || it in 'A'..'Z' || it in ">』()（） 　" }
            }
        }
        val splitName = confirmedCodeInsideActorName(row, inputs)
        val codes = searchCodes + knownWords + connectors + romanGroups + beforeAskedPerson + completeMixedNumberGroups(row.input) +
            groupCodesInterruptingSpeech(row.input)
        return (codes + listOfNotNull(splitName, beforeMeal)).mapNotNull { code ->
            val edit = AiPurifyEdit(row.id, code.range.first, code.value, "", "noise")
            edit.takeUnless { protected(row, it, mixed = true) }
        }
    }

    private fun groupCodesInterruptingSpeech(text: String): Sequence<MatchGroup> {
        fun number(char: Char): Boolean = char.isDigit() || canBeDistributorDigit(char) || enclosed.matches(char.toString())

        val beforePause = groupCodeBeforeSpeechPause.findAll(text).mapNotNull { match ->
            val code = match.groups[1]!!
            val body = code.value.drop(1)
            val pinyin = pinyinNumber.findAll(body).count()
            val symbols = pinyinNumber.replace(body, "")
            code.takeIf {
                pinyin >= 2 && symbols.any { it in "+＋" } && number(symbols.last()) &&
                    symbols.count(::number) + pinyin in 8..12 &&
                    symbols.all { number(it) || it.isWhitespace() || it in "（）()+＋" }
            }
        }
        val beforeMutter = groupCodeBeforeQuietSpeech.findAll(text).mapNotNull { match ->
            val code = match.groups[1]!!
            val body = code.value.dropLast(1)
            code.takeIf {
                canBeDistributorDigit(body.first()) && enclosed.findAll(body).take(2).count() == 2 &&
                    romanDigits.containsMatchIn(body) && body.any { it in "><|[])" } &&
                    body.count(::number) >= 6 && body.all {
                        number(it) || it.isWhitespace() || it in "IVXL()（）[]<>|！!+＋"
                    }
            }
        }
        val beforeActivity = groupCodeBeforeVisitActivity.findAll(text).mapNotNull { match ->
            val digits = match.groupValues[2]
            match.groups[1]?.takeIf {
                digits.any { it in "OoＯｏ" } &&
                    digits.count { canBeDistributorDigit(it) && it !in hanNumerals } >= 4 &&
                    digits.all { it in "OoＯｏ" || number(it) }
            }
        }
        val sentenceTail = groupCodeAfterFinalParticle.findAll(text).mapNotNull { match ->
            val span = match.groups[1]!!
            val body = span.value.dropLast(1)
            span.takeIf {
                canBeDistributorDigit(body.first()) && body.count(::number) >= 7 &&
                    body.count { it in 'A'..'Z' } >= 2 && body.count { it in "」』" } == 1 &&
                    body.any { it in "（(" } && body.any { it in "）)" } &&
                    body.any { it.code == 0x60 } && body.all {
                        number(it) || it.isWhitespace() || it in "亿億（）()」』?？_+-ABCDEFGHIJKLMNOPQRSTUVWXYZ" ||
                            it.code == 0x60
                    }
            }
        }
        return beforePause + beforeMutter + beforeActivity + sentenceTail + splitPinyinGroupTails(text)
    }

    private fun splitPinyinGroupTails(text: String): Sequence<MatchGroup> =
        splitPinyinGroupTail.findAll(text).mapNotNull { match ->
            val code = match.groups[1]!!
            val body = code.value.dropLast(1)
            val syllable = splitNumberSyllable.findAll(body).singleOrNull() ?: return@mapNotNull null
            if (!pinyinNumber.matches(syllable.value.filterNot(Char::isWhitespace))) return@mapNotNull null
            val roman = romanGroupToken.findAll(body).map { it.value }.toList()
            if (roman.size < 2 || roman.none { it.length > 1 } || roman.any { it !in romanGroupDigits }) {
                return@mapNotNull null
            }
            val figures = romanGroupToken.replace(body.removeRange(syllable.range), "")
            if (figures.count { it in "」』" } != 1) return@mapNotNull null
            val digits = figures.filterNot { it in "」』" }
            code.takeIf {
                digits.length + roman.size + 1 in 9..12 && digits.all { canBeDistributorDigit(it) || it == '氵' } &&
                    digits.count { it !in hanNumerals } >= 5 &&
                    quoteDefect(text.removeRange(code.range)) <= quoteDefect(text)
            }
        }

    private fun confirmedCodeInsideActorName(row: AiPurifyInput, inputs: List<AiPurifyInput>): MatchGroup? {
        val code = codeInsideActorName.find(row.input)?.groups?.get(1) ?: return null
        val body = code.value.dropLast(1)
        val digits = body.filter(::isHan)
        val hasMarkedDigit = markedNumeral.containsMatchIn(body) || body.any { it in '〡'..'〩' }
        if (digits.length < 5 || digits.any { !canBeDistributorDigit(it) && it != '思' && it !in '〡'..'〩' } ||
            !canBeDistributorDigit(body.first()) || !hasMarkedDigit ||
            romanDigits.findAll(body).take(2).count() < 2 || body.count(::mixedMark) < 3
        ) return null
        val first = row.input[code.range.first - 1]
        val last = row.input[code.range.last + 1]
        val name = "$first$last"
        val alternative = "$first${body.first()}$last"
        val otherRows = inputs.filter { it.id != row.id }
        return code.takeIf {
            otherRows.count { it.input.trimStart().startsWith(name) } >= 3 &&
                otherRows.none { alternative in it.input }
        }
    }

    private fun inlineGroupBeforeProse(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        verifiedPinyinGroupBeforeLocation(row)?.let { return it }
        val marker = inlineTaggedGroup.find(row.input)?.groups?.get(1) ?: return null
        val code = marker.value.dropLast(3)
        val han = code.filter(::isHan)
        if (han.length < 6 || han.any { char ->
                !AiPurifySourceEvidence.numericAlias(char) && !AiPurifyBookWatermarks.isObfuscatedDigit(char)
            } || !bracketedNumeral.containsMatchIn(code) || markedNumeral.findAll(code).take(2).count() != 2 ||
            pinyinNumber.replace(code, "").any { it.isAsciiLetter() }
        ) return null
        val edit = AiPurifyEdit(row.id, marker.range.first, marker.value, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun verifiedPinyinGroupBeforeLocation(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val match = pinyinGroupBeforeLocation.find(row.input) ?: return null
        val raw = match.groupValues[2].lowercase()
        val digits = pinyinNumber.replace(raw, "")
        if (digits == raw || digits.length !in 7..12 || digits.all { it in hanNumerals } ||
            digits.any { !canBeDistributorDigit(it) && it != '污' }
        ) return null
        val marker = match.groups[1]!!
        val edit = AiPurifyEdit(row.id, marker.range.first, marker.value, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun silentDialoguePromotion(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val code = codeInSilentDialogue.matchAt(row.input, 0)?.groups?.get(1) ?: return null
        if (quoteDefect(row.input) != 0) return null
        val payload = code.value.dropLast(1)
        val aliases = payload.filter(::isHan)
        if (aliases.length < 6 || aliases.any { !AiPurifySourceEvidence.numericAlias(it) && it != '拔' } ||
            bracketedNumeral.matchAt(payload, 0) == null || !enclosed.containsMatchIn(payload) || !isCodedSpan(code.value)
        ) return null
        return AiPurifyEdit(row.id, code.range.first, code.value, "", "noise")
    }

    private fun exceptionClausePromotion(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val code = codeInExceptionClause.find(row.input)?.groups?.get(1) ?: return null
        return verifiedMarkedPromotion(row, code)
    }

    private fun verifiedMarkedPromotion(row: AiPurifyInput, code: MatchGroup): AiPurifyEdit? {
        if (code.value.count(::mixedMark) < 4 || markedNumeral.findAll(code.value).take(2).count() < 2 ||
            !isCodedSpan(code.value)
        ) return null
        return AiPurifyEdit(row.id, code.range.first, code.value, "", "noise")
            .takeUnless { protected(row, it, mixed = true) }
    }

    private fun verifiedGroupBeforeAdditionalClause(row: AiPurifyInput): AiPurifyEdit? {
        val text = row.input
        val payload = groupBeforeAdditionalClause.find(text)?.groups?.get(1) ?: return null
        val body = payload.value.drop(1).dropLast(1)
        val digits = body.filter(::isHan)
        if (text.count { it == '"' } != 1 || digits.length !in 7..12 ||
            digits.count { AiPurifyBookWatermarks.isObfuscatedDigit(it) } < digits.length - 1 ||
            !markedNumeral.containsMatchIn(body) || body.count { it in "!！\u0060｀" } < 2
        ) return null
        val edit = AiPurifyEdit(row.id, payload.range.first, payload.value, "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun dialoguePromotion(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph) return null
        val text = row.input
        val tail = plainGroupChatTail.find(text)
        if (tail != null && tail.groupValues[1].count(AiPurifySourceEvidence::numericAlias) >= 7 &&
            tail.groupValues[1].count { !AiPurifySourceEvidence.numericAlias(it) } <= 2
        ) return AiPurifyEdit(row.id, tail.range.first, tail.value, "", "noise")
        val inline = groupCodeBeforeParticle.find(text) ?: return null
        val code = inline.value.drop(1)
        if (!isHan(text.getOrNull(inline.range.first - 1)) ||
            code.count(AiPurifySourceEvidence::numericAlias) < 5 ||
            code.count { isHan(it) && it !in "〸〹〺" && !AiPurifySourceEvidence.numericAlias(it) } > 3 ||
            code.count { mixedMark(it) || it in "#〺〔〕" } < 2 ||
            !enclosed.containsMatchIn(code)
        ) return null
        return AiPurifyEdit(row.id, inline.range.first, inline.value, "", "noise")
    }

    private fun scenePromotion(row: AiPurifyInput): AiPurifyEdit? {
        if (!row.wholeParagraph || !row.input.startsWith('…')) return null
        val text = row.input
        val prefix = text.takeWhile { it == '…' }.length
        val payload = text.substring(prefix).trimEnd('…').trim()
        if (payload.length !in 8..64) return null
        val explicit = prefix >= 2 && encodedPromotion.find(payload)?.range?.last == payload.lastIndex &&
            markedPromotionPayload(payload) && !ordinaryProseRun.containsMatchIn(payload)
        val framed = text.endsWith('…') && payload.first() in "群峮羣囷裙裠" && payload.length <= 20 &&
            enclosed.containsMatchIn(payload) && payload.count(AiPurifySourceEvidence::numericAlias) >= 5 &&
            payload.none { it in "。！？；“”「」" }
        if (!explicit && !framed) return null
        val start = text.indexOf(payload, prefix)
        return AiPurifyEdit(row.id, start, payload, "", "noise")
    }

    private fun promotionBeforeQuestion(row: AiPurifyInput): AiPurifyEdit? {
        val text = row.input
        val ending = questionEnding.find(text) ?: return null
        val start = encodedPromotion.findAll(text, (ending.range.first - 64).coerceAtLeast(0))
            .singleOrNull { it.range.last < ending.range.first }?.range?.first ?: return null
        if (!isHan(text.getOrNull(start - 1))) return null
        val payload = text.substring(start, ending.range.first)
        if (!markedPromotionPayload(payload) || payload.count(AiPurifySourceEvidence::numericAlias) < 5 ||
            ordinaryProseRun.containsMatchIn(payload)
        ) return null
        return AiPurifyEdit(row.id, start, payload, "", "noise").takeUnless { protected(row, it, mixed = true) }
    }

    private fun denseFigureEdits(
        row: AiPurifyInput,
        inputs: List<AiPurifyInput>,
        rowDrafts: List<AiPurifyEdit>,
        figures: List<MatchResult>,
    ): List<AiPurifyEdit> = buildList {
        val text = row.input
        val formal = figures.map { it.value }.filter { it.singleOrNull()?.let { c -> c in soundLikeNumber && c != '气' } == true }
        val allFormal = formal.size >= 8 && formal.distinct().size >= 5 &&
            text.substringAfterLast('”', "").count(::mixedMark) >= 2
        val diverseDigits = allFormal || figures.map { it.value }.filter { markedNumeral.matches(it) }.distinct().size >= 4
        val manyMarkers = figures.count { it.value != "气" } >= 8 && figures.count {
            markedNumeral.matches(it.value) || it.value.length > 1 || it.value != "气" && it.value.single() in soundLikeNumber
        } >= 5
        for (figure in figures) {
            val start = figure.range.first
            val end = figure.range.last + 1
            val left = text.getOrNull(start - 1)
            val right = text.getOrNull(end)
            val joined = if (isHan(left) && isHan(right)) "$left$right" else ""
            val edit = AiPurifyEdit(row.id, start, figure.value, "", "noise")
            val leftText = text.substring(0, start)
            val rightText = text.substring(end)
            val yearsAfterPause = manyMarkers && left == '多' && rightText.startsWith("年未见") &&
                figure.value in setOf("0", "０", "〇", "零")
            val continuesName = manyMarkers && leftText.length >= 2 && isHan(right) &&
                leftText[leftText.length - 2] in surnames &&
                (leftText.takeLast(2) + right).let { name ->
                    inputs.asSequence().filter { it.id != row.id && name in it.input }.take(2).count() == 2
                }
            val restoresDensePhrase = manyMarkers && (
                denseWordBridge.any { (head, tail) -> leftText.endsWith(head) && rightText.startsWith(tail) } ||
                    interruptedDirection.find(text, (start - 3).coerceAtLeast(0))?.range?.last == start ||
                    interruptedBed.find(text, (start - 3).coerceAtLeast(0))?.range?.last == start ||
                    left == '…' && right == '…' ||
                    left in "，,。！？".toList() && pluralPronoun.containsMatchIn(rightText) ||
                    leftText.takeLast(26).contains("虽然") && isHan(left) && coordinatedSubject.containsMatchIn(rightText)
                )
            val particleAfterFigure = diverseDigits && left in "，,。——…".toList() &&
                loneNumberBeforeParticle.containsMatchIn(rightText) &&
                (figure.value.singleOrNull()?.let { it.isDigit() || it in soundLikeNumber } == true)
            val nearTitle = figure.value.singleOrNull() == '气' && left == '的' && right == '手' &&
                leftText.takeLast(45).contains(Regex("""(?:牵|拉|抓|握|捏|挽)起"""))
            val compactRight = rightText.take(10).filterNot { enclosed.matches(it.toString()) }
            val subject = (2..4).map { compactRight.take(it) }.any { name ->
                name.length >= 2 && name.first() in surnames && name.all(::isHan) &&
                    capitalFollowVerbs.containsMatchIn(compactRight.drop(name.length)) &&
                    inputs.count { it.id != row.id && name in it.input } >= 2
            }
            val corroborating = rowDrafts.any { draft ->
                draft.type == "noise" && draft.new.isEmpty() && draft.start <= start && draft.end >= end
            }
            val breaksClause = (diverseDigits || corroborating) && (
                left in "—…".toList() && rightText.startsWith("只见") ||
                    left in "，,".toList() && subject ||
                    afterSpokenColon.containsMatchIn(leftText) && right in "“「".toList() ||
                    right in "，,".toList() && (possessiveHand.containsMatchIn(leftText) ||
                        incompleteCount.containsMatchIn(leftText))
                )
            val strayOrdinaryFigure = figure.value.singleOrNull()?.let { it in "二三四五六七八九" } == true &&
                !rightText.isEmpty() && rightText.first() !in countingWords &&
                (bareTime.containsMatchIn(leftText) && right in ",，".toList() ||
                    diverseDigits && lightBeforeFigure.containsMatchIn(leftText) &&
                    rightText.length >= 2 && right == '下' && rightText[1] in "，,。" ||
                    numeralAfterVoice.containsMatchIn(leftText) && rightText.startsWith("大恩") ||
                    left in "那这".toList() && strandedArticles.find(text, start - 1)?.range?.first == start - 1 &&
                    (2..4).any { count ->
                        val phrase = rightText.take(count)
                        phrase.length == count && phrase.all(::isHan) &&
                            inputs.count { it.id != row.id && "$left$phrase" in it.input } >= 1
                    } ||
                observedNumeralNoise.find(text, (start - 2).coerceAtLeast(0))?.range?.last == start &&
                    (rowDrafts.any(edit::sameChange) || diverseDigits && bareInstrument.containsMatchIn(rightText)))
            val directFigure = diverseDigits && (markedNumeral.matches(figure.value) &&
                (isHan(left) || isHan(right)) &&
                left?.isDigit() != true && right?.isDigit() != true ||
                pinyinNumber.matches(figure.value) && (isHan(left) && (isHan(right) || right in ",，".toList()) ||
                    left in "，,".toList() && narrativeTransition.containsMatchIn(rightText)) ||
                figure.value.singleOrNull()?.let { it in "壹贰叁肆伍陆柒捌玖貳參陸" } == true &&
                (left !in hanNumerals.toList() && right !in hanNumerals.toList() &&
                (isHan(left) || isHan(right)) ||
                left in "在到从往".toList() && numberedPlace.containsMatchIn(rightText) ||
                allFormal && rightText.take(2) in setOf("一旁", "一边", "一眼", "一笑", "一会")) ||
                figure.value in setOf("〇", "零") && (isHan(left) && isHan(right)) &&
                (allFormal || rightText.startsWith("近来") || leftText.endsWith("近来") ||
                    leftText.takeLast(2) in setOf("上面", "下面", "旁边", "身前", "身后") &&
                        rightText.take(1) in setOf("镌", "挂", "刻", "写", "站", "置", "放", "摆", "浮", "有")))
            val boundOrdinaryFigure = diverseDigits && figures.size >= 8 && figure == figures.last() &&
                figure.value.singleOrNull()?.let { it in hanNumerals } == true &&
                right in "。！？".toList() && finishedNegatedAction.containsMatchIn(leftText)
            val recognized = left != '第' && (restoresDensePhrase || yearsAfterPause || continuesName ||
                nearTitle || strayOrdinaryFigure || breaksClause || directFigure ||
                boundOrdinaryFigure || particleAfterFigure ||
                joined in strongPairs ||
                closingWatermark.containsMatchIn(text.substring((start - 1).coerceAtLeast(0), (end + 1).coerceAtMost(text.length))) ||
                figure.value.length > 1 && isHan(left) && isHan(right) &&
                    rowDrafts.any { it.type == "noise" && it.new.isEmpty() &&
                        it.start <= start && it.end >= end } ||
                left in "在从往到".toList() && normalPlaceAfterMarker.containsMatchIn(text.substring(end)) ||
                isHan(left) && isHan(right) && joinedPhrase(row, edit, inputs) != null ||
                figure.value.singleOrNull()?.let { it in soundLikeNumber && it != '气' } == true &&
                    left in "“，,:：。！？”".toList() ||
                figure.value.singleOrNull()?.let { it in soundLikeNumber && it != '气' } == true &&
                    right in "“，,:：。！？”".toList())
            if (recognized && !protected(row, edit, quantityIsParticle = particleAfterFigure || yearsAfterPause)) add(edit)
        }
    }

    private fun groupBeforeReportedSubject(row: AiPurifyInput, inputs: List<AiPurifyInput>): AiPurifyEdit? {
        val text = row.input
        if (!text.startsWith("君羊")) return null
        val boundary = (10..minOf(18, text.length - 5)).filter { end ->
            val digits = text.substring(2, end)
            enclosed.containsMatchIn(digits) && digits.any { it in 'A'..'Z' } &&
                digits.count { AiPurifySourceEvidence.numericAlias(it) || it in groupNumberHomophones } >= 6 &&
                digits.all { isHan(it) || it in 'A'..'Z' || it.isDigit() || enclosed.matches(it.toString()) } &&
                (2..4).any { length ->
                    val name = text.substring(end, end + length)
                    name.all(::isHan) && reportAction.containsMatchIn(text.substring(end + length)) &&
                        inputs.asSequence().filter { it.id != row.id && name in it.input }.take(2).count() == 2
                }
        }.singleOrNull() ?: return null
        val edit = AiPurifyEdit(row.id, 0, text.take(boundary), "", "noise")
        return edit.takeUnless { protected(row, it, mixed = true) }
    }

    private fun pinyinFigures(row: AiPurifyInput, figures: List<MatchResult>): List<AiPurifyEdit> {
        val text = row.input
        val candidates = figures.filter { match ->
            val left = text.getOrNull(match.range.first - 1)
            val right = text.getOrNull(match.range.last + 1)
            pinyinNumber.matches(match.value) && (isHan(left) && isHan(right) ||
                left in ":：,，".toList() && (isHan(right) || right in "“「".toList()))
        }
        if (candidates.size < 6 || candidates.map { it.value }.distinct().size < 5) return emptyList()
        return candidates.mapNotNull { match ->
            val edit = AiPurifyEdit(row.id, match.range.first, match.value, "", "noise")
            edit.takeUnless { protected(row, it) }
        }
    }

    private fun completedNames(inputs: List<AiPurifyInput>): List<AiPurifyEdit> {
        val named = inputs.mapNotNull { row -> nameAtStart.find(row.input)?.groups?.get(1)?.let { row to it } }
        val aliases = named.filter { (_, word) -> word.value.length == 3 }.map { (_, word) -> word.value }.distinct()
        return named.mapNotNull { (row, word) ->
            if (word.value.length != 2 || named.count { (_, other) -> other.value == word.value } != 1) return@mapNotNull null
            val complete = aliases.filter { it.startsWith(word.value) }.singleOrNull() ?: return@mapNotNull null
            if (inputs.count { it.id != row.id && complete in it.input } < 3) return@mapNotNull null
            AiPurifyEdit(row.id, word.range.first, word.value, complete, "typo")
        }
    }

    private fun roomOwnerNames(inputs: List<AiPurifyInput>): List<AiPurifyEdit> {
        val rows = inputs.associateBy { it.id }
        return inputs.flatMap { row ->
            val following = rows[row.id + 1]?.input ?: return@flatMap emptyList()
            if (!refersBackToRoom.containsMatchIn(following)) return@flatMap emptyList()
            roomOwner.findAll(row.input).mapNotNull { match ->
                val owner = match.groups[1]!!
                if (inputs.any { it.id != row.id && owner.value in it.input }) return@mapNotNull null
                val candidates = (1 until owner.value.lastIndex).map { owner.value.removeRange(it, it + 1) }.distinct()
                    .filter { name -> name in following && inputs.count { it.id != row.id && name in it.input } >= 3 }
                val name = candidates.singleOrNull() ?: return@mapNotNull null
                AiPurifyEdit(row.id, owner.range.first, owner.value, name, "typo")
            }.toList()
        }
    }

    private fun matchesWatermarkAffix(text: String): Boolean =
        text.count(::mixedMark) >= 3 &&
            (text.contains(Regex("""[群峮羣]\s*[0-9０-９]?$""")) ||
                text.firstOrNull() in "〛〙〘〚〫".toList() &&
                text.lastOrNull() in "囷峮裠群羣宭".toList() &&
                text.count { it.isAsciiLetter() } >= 4)

    private fun scatteredNumberEdits(row: AiPurifyInput, drafts: List<AiPurifyEdit>): List<AiPurifyEdit> {
        val text = row.input
        val group = groupBeforeDemonstrative.find(text)?.groups?.get(1) ?: return emptyList()
        val separator = text.indexOf(".,", group.range.last + 1)
        if (separator < 0) return emptyList()
        val speech = text.indexOf(":.", separator + 2)
        if (speech < 0 || speech - separator > 95 || text.getOrNull(speech + 2) !in "“「".toList()) return emptyList()
        val figures = (separator + 2 until speech).filter { offset ->
            val c = text[offset]
            AiPurifySourceEvidence.numericAlias(c) && c !in hanNumerals &&
                isHan(text.getOrNull(offset - 1)) && isHan(text.getOrNull(offset + 1))
        }
        if (figures.map { text[it] }.distinct().size < 6 &&
            figures.count { start -> drafts.any { it.start == start && it.old.length == 1 && it.new.isEmpty() } } < 5
        ) return emptyList()
        return (figures + listOf(group.range.first, separator, speech + 1)).mapNotNull { offset ->
            val edit = AiPurifyEdit(row.id, offset, text[offset].toString(), "", "noise")
            edit.takeUnless { protected(row, it) }
        }
    }

    private fun boundGroupInvite(row: AiPurifyInput): List<AiPurifyEdit> {
        val text = row.input
        return boundedGroupInvite.findAll(text).mapNotNull { marker ->
            val start = text.lastIndexOfAny(charArrayOf('，', '。', '！', '？', '；'), marker.range.first - 1) + 1
            val end = marker.range.last + 1
            val payload = text.substring(start, end).trimStart()
            val preamble = text.substring(start, marker.range.first)
            if (preamble.length !in 5..45 || preamble.count(::mixedMark) < 4 ||
                preamble.any { isHan(it) && !AiPurifySourceEvidence.numericAlias(it) && !unusualMark(it) } ||
                !isHan(text.getOrNull(end))
            ) return@mapNotNull null
            val edit = AiPurifyEdit(row.id, end - payload.length, payload, "", "noise")
            edit.takeUnless { protected(row, it, mixed = true) }
        }.toList()
    }

    private fun markedPromotionPayload(text: String): Boolean =
        text.length in 8..64 && (text.count(::mixedMark) >= 4 &&
            (encodedPromotion.containsMatchIn(text) || maskedPromotion.containsMatchIn(text.filter(::isHan)) ||
                codedPromotion.containsMatchIn(text.filter(::isHan)) ||
                codedGroup.containsMatchIn(text.filterNot { it in "″”" })) ||
                text.count(::mixedMark) >= 2 && text.any { it in "〻〼〙〸〮〢〛" } &&
                AiPurifySourceEvidence.numericHomophones(text) ||
                text.count(::mixedMark) >= 2 && wholeCodedName.containsMatchIn(text) &&
                AiPurifySourceEvidence.numericHomophones(text))

    private fun isStandaloneAd(row: AiPurifyInput, old: String): Boolean {
        return row.wholeParagraph && row.input == old &&
            leadingAd.containsMatchIn(old) && !structural.containsMatchIn(old) &&
            old.none { it in "“”「」" } &&
            (!old.startsWith("本书由") || promotion.containsMatchIn(old))
    }

    private fun direct(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.type == "ad") return true
        if (edit.new.isNotEmpty()) {
            if (edit.type != "typo" || edit.old.length != 1) return false
            if (edit.old == "到" && edit.new == "道" &&
                speechAttribution.findAll(row.input).any { it.range.last == edit.start } ||
                edit.old == "吧" && edit.new == "罢" && edit.start == 1 && spokenSequence.containsMatchIn(row.input)
            ) return true
            return (edit.old in listOf("幺", "麽") && edit.new == "么" &&
                row.input.getOrNull(edit.start - 1) in listOf('什', '怎', '那', '这', '多')) ||
                edit.old == "擡" && edit.new == "抬"
        }
        if (edit.type == "typo") return false
        if (edit.start == 0 && row.wholeParagraph && edit.old.singleOrNull()?.let {
                it in 'Ａ'..'Ｚ' || it in 'ａ'..'ｚ'
            } == true && clippedTransition.containsMatchIn(row.input.substring(edit.end))
        ) return true
        return edit.old.all { it == '\uFFFD' || Character.getType(it) == Character.PRIVATE_USE.toInt() } ||
            (edit.old.all { enclosed.matches(it.toString()) } &&
                (edit.start == 0 && row.wholeParagraph && looksEmbedded(row, edit) &&
                    (contextHasPrefix(row) || row.input.getOrNull(edit.end) in "“「".toList()) ||
                    edit.start > 0 && (looksEmbedded(row, edit) || row.input.count(::unusualMark) >= 2 &&
                        (isHan(row.input.getOrNull(edit.start - 1)) || isHan(row.input.getOrNull(edit.end))) &&
                        (row.input.getOrNull(edit.start - 1) in normalPunctuation.toList() ||
                            row.input.getOrNull(edit.end) in (normalPunctuation + "—》").toList())))) ||
            looksLikeEmbeddedPromotion(edit.old)
    }

    private fun corroborated(row: AiPurifyInput, edit: AiPurifyEdit, drafts: List<AiPurifyEdit>, inputs: List<AiPurifyInput>): Boolean {
        val same = drafts.any(edit::sameChange)
        if (edit.new.isEmpty() && repairsRepeatedOpener(row.input, edit)) return true
        if (edit.new.isEmpty() && edit.old == "另" &&
            reflexiveIntrusion.findAll(row.input).any { it.range.first == edit.start }
        ) return true
        if (edit.new.isEmpty() && edit.old in listOf("放出", "发出") &&
            row.input.substring(edit.end).startsWith("传出一声")
        ) return true
        if (edit.type == "typo") {
            if (edit.new.isNotEmpty()) return hasWordEvidence(row, edit, inputs)
            return duplicateParticle(row, edit)
        }
        if (edit.new.isNotEmpty()) return false
        if (isMaskedPromotion(row, edit.start, edit.end, edit.old)) return true
        if (edit.old == "!" && row.input.getOrNull(edit.start - 1) in listOf(':', '：') &&
            row.input.getOrNull(edit.end) in listOf('“', '「', '"')
        ) return true
        if (duplicateParticle(row, edit)) return true
        if (looksLikeEmbeddedPromotion(edit.old)) return true
        val covered = drafts.any { it.new.isEmpty() && it.start <= edit.start && it.end >= edit.end }
        if (obfuscated(edit.old) && (covered || edit.old.count(::unusualMark) >= 2)) return true
        if (hasBoundaryEvidence(row, edit, inputs)) return true
        val terminal = row.wholeParagraph && edit.end == row.input.length &&
            row.input.substring(0, edit.start).trimEnd().lastOrNull() in sentenceEnd.toList()
        if (same && terminal && strayPinyinTail.matches(edit.old) &&
            row.input.count(::unusualMark) >= 2
        ) return true
        if (covered && terminal && (fullWidthLetter.matches(edit.old) ||
                edit.old in listOf(":", "：") && nearbyWatermarks(row, inputs) >= 2)
        ) return true
        if (isMixedWatermark(row, edit.start, edit.end, edit.old)) {
            if (joinedPhrase(row, edit, inputs) != null ||
                same && (repairsLeadingQuotePollution(row, edit) ||
                    edit.start == 0 && row.input.getOrNull(edit.end) == '　' ||
                    row.input.substring(edit.end).trimStart().firstOrNull() == '着' &&
                        isHan(row.input.getOrNull(edit.start - 1)) ||
                    edit.old.count(::mixedMark) >= 3 && edit.old.any { it in "^_<>[]" } &&
                        edit.old.count(::isHan) < 10)
            ) return true
        }
        if (same && edit.end == row.input.length && edit.old.singleOrNull()?.let { it in "+±^=" } == true &&
            isHan(row.input.getOrNull(edit.start - 1)) && row.input.count { it in "+±^=" } == 1
        ) return true
        if (edit.old.any { it in normalPunctuation }) {
            return covered && edit.start == 0 && edit.old in listOf(":", "：") &&
                contextHasPrefix(row) && row.before.orEmpty().trimEnd().lastOrNull() in listOf(':', '：') &&
                row.input.getOrNull(edit.end) in "“「".toList()
        }
        if (watermarkNumeral.matches(edit.old) && isHan(edit.old.single())) {
            val before = row.input.getOrNull(edit.start - 1)
            val after = row.input.substring(edit.end)
            val clearLocative = before in "在从往到向".toList() &&
                locative.containsMatchIn(after)
            return covered && (clearLocative && nearbyWatermarks(row, inputs) >= 2 ||
                narrativeTransition.containsMatchIn(after) && before in "，,".toList() &&
                    enclosed.findAll(row.input).take(2).count() == 2 ||
                row.input.count(::unusualMark) >= 2 && joinedPhrase(row, edit, inputs) != null)
        }
        if (edit.start == 0 && covered && edit.old.length == 1 && row.wholeParagraph &&
            (surroundedByPrefixMarks(row) || nearbyWatermarks(row, inputs) >= 2 && hasPrefixStem(row, edit, inputs))
        ) return true
        if (edit.old.singleOrNull()?.isDigit() == true &&
            (looksEmbedded(row, edit) ||
                row.input.getOrNull(edit.start - 1) in "，,".toList() &&
                    narrativeTransition.containsMatchIn(row.input.substring(edit.end)) &&
                    enclosed.findAll(row.input).take(2).count() == 2)
        ) return covered || nearbyWatermarks(row, inputs) >= 2
        val introducedQuote = row.input.getOrNull(edit.start - 1) in ":：".toList() &&
            row.input.getOrNull(edit.end) in "“「".toList()
        return covered && (pinyinNumber.matches(edit.old) || fullWidthLetter.matches(edit.old) ||
            edit.old.singleOrNull()?.let(::unusualMark) == true) &&
            (looksEmbedded(row, edit) || edit.start == 0 && (contextHasPrefix(row) || nearbyWatermarks(row, inputs) >= 2) ||
                introducedQuote && (row.input.count(::unusualMark) >= 2 ||
                    embeddedPinyin.findAll(row.input).take(3).count() == 3))
    }

    private fun looksLikeEmbeddedPromotion(text: String): Boolean =
        promotion.containsMatchIn(text) && text.count(::unusualMark) >= 3 &&
            !proseRun.containsMatchIn(text) && text.none { it in "。！？；" }

    private fun isMaskedPromotion(row: AiPurifyInput, start: Int, end: Int, token: String): Boolean =
        token.count(::mixedMark) >= 5 && !proseRun.containsMatchIn(token) &&
            maskedPromotion.containsMatchIn(token.filter(::isHan)) &&
            quoteDefect(row.input.removeRange(start, end)) <= quoteDefect(row.input)

    private fun obfuscated(text: String): Boolean {
        if (text.any { it in "。！？“”「」" } || proseRun.containsMatchIn(text)) return false
        val marks = text.count(::unusualMark)
        return marks >= 2 || marks >= 1 && (text.any { it in 'a'..'z' || it in 'A'..'Z' } ||
            text.any { it in "_{}[]|〘〙" || Character.getType(it) == Character.NON_SPACING_MARK.toInt() }) ||
            text.length >= 6 && romanFragment.containsMatchIn(text)
    }

    private fun repeatedWatermark(row: AiPurifyInput, token: String): List<AiPurifyEdit> {
        val suspected = when {
            pinyinNumber.matches(token) && embeddedPinyin.findAll(row.input).take(3).count() == 3 ->
                embeddedPinyin.findAll(row.input).filter { it.value == token }
            token.length == 1 && token.single().isDigit() && row.input.count(::unusualMark) >= 2 ->
                Regex(Regex.escape(token)).findAll(row.input).filter { match ->
                    val from = match.range.first
                    val to = match.range.last + 1
                    row.input.getOrNull(from - 1)?.isDigit() != true &&
                        row.input.getOrNull(to)?.isDigit() != true
                }
            else -> return emptyList()
        }
        return suspected.mapNotNull { match ->
            val edit = AiPurifyEdit(row.id, match.range.first, token, "", "noise")
            edit.takeUnless { protected(row, it) }
        }.toList()
    }

    private fun duplicateParticle(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.old.length != 1 || edit.new.isNotEmpty()) return false
        return repeatedParticle.findAll(row.input).any { edit.start in it.range }
    }

    private fun looksEmbedded(row: AiPurifyInput, edit: AiPurifyEdit): Boolean {
        if (edit.start == 0) {
            return row.input.length > edit.end && row.input[edit.end].let { it.isLetter() || it in "“「" }
        }
        return (row.input.getOrNull(edit.start - 1)?.isLetter() == true &&
            row.input.getOrNull(edit.end)?.isLetter() == true) ||
            (row.input.substring(edit.end).trimStart().firstOrNull()?.let { it in sentenceEnd } == true &&
                row.input.getOrNull(edit.start - 1)?.isLetter() == true) ||
            (edit.end == row.input.length && row.input.substring(0, edit.start).trimEnd().lastOrNull() in
                (sentenceEnd + "#＃").toList())
    }

    private fun unusualMark(char: Char): Boolean =
        enclosed.matches(char.toString()) || char in "∑∥∴≥≈∽♂♀▲∠≦∷〓〨〖≮＂℃№⊥∈∞∧＋＄"

    private fun corroboratesInsertion(edit: AiPurifyEdit, drafts: List<AiPurifyEdit>): Boolean =
        edit.type == "typo" && edit.new.length == edit.old.length + 1 && drafts.any(edit::sameChange) &&
            deletedRanges(edit.new, edit.old)?.singleOrNull()?.let { inserted ->
                edit.new[inserted.first] !in optionalInsertions
            } == true

    private fun nonOverlapping(edits: List<AiPurifyEdit>): List<AiPurifyEdit> {
        val unique = edits.distinctBy { listOf(it.id, it.start, it.old, it.new) }
        return unique.groupBy { it.id }.values.flatMap { row ->
            row.sortedBy { it.start }.filter { edit ->
                row.none { other -> other != edit && other.start < edit.end && edit.start < other.end }
            }
        }
    }
}
