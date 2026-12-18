package com.retro99.mobi.implementation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One table of sentences, each written in the code page a real file would use, and what [decodeDocument] must give back.
 * Central European text is tried in Windows-1250 and in ISO-8859-2 (Latin-2); Western text in Windows-1252.
 * An entry with a [Case.chosen] text cannot be told apart from its bytes: the table pins the reading the scorer gives it.
 * The sentences are free text written for this test, plus every sentence the earlier decoding rounds failed on.
 */
class TextEncodingCorpusTest {
    private class Case(val text: String, val encoding: String, val chosen: String = text)

    private val central = listOf(
        "Žena věří, že dítě přijde, až bude mít svůj vlastní klidný a příjemný život.",
        "Už jsem doma.",
        "Dobrý den, jak se máte? Děkuji.",
        "Žádný problém.",
        "Już wróciłem do domu.",
        "Może już dziś ją zobaczę, ale nie jestem pewien.",
        "Łódź jest miastem.",
        "Źródło jest tutaj.",
        "Łukasz mieszka w Łodzi.",
        "Dzień dobry, proszę o pomoc.",
        "PROSZĘ O POMOC. DZIĘKUJĘ BARDZO.",
        "Ľúbezné ďaleké hory.",
        "Šaliansky šašo žije v Žiline, šťastný a spokojný.",
        "Árvíztűrő tükörfúrógép. Ő és Ű betűk, őszi műsor.",
        "Egy szép őszi napon hűvös szél fújt.",
        "Čez šumo že šla je žena, čeprav šele čez čas, žal.",
        "Dječak ide u školu, a đak čita knjigu kući.",
        "Litwo! Ojczyzno moja! ty jesteś jak zdrowie; ile cię trzeba cenić, ten tylko się dowie, kto cię stracił. Żółć, gęślą jaźń.",
        "Příliš žluťoučký kůň úpěl ďábelské ódy. Šíleně žluťoučký kůň.",
        "Šmarna gora, Škofja Loka, Žiri.",
        "Žabe skačejo čez šolo.",
        "Šola je že čez cesto.",
        "Mały łoś ściął żółtą łąkę.",
        "Řeka teče kolem města, žena šla domů.",
        "Ať žije šťastný život, žluťoučký kůň ďábelsky řádí.",
        "Żeby się nie zgubić, wejdź na ścieżkę. Dźwięk się niesie, więc nie zwlekaj, ćmy śpimy.",
        "Świeże źródło śpiewa, dźwięk się niesie, a ćmy śpią.",
        "Gdzie jest ścieżka? Źle się czuję, ćwiczę więcej.",
        "Mały łosoś żółtą łąkę kąpał.",
        "Są ważne łóżka, ale żaden gąszcz nie zgasł.",
        "Książka jest bardzo dobra, łączy ludzi.",
        "Ľudia ľahko ľúbia, ôsmy deň a krásny ľud hľadá ľahký spôsob, ľúto.",
        "Już może być też",
        "ŁĄKA ŁAŹNIA ŹLE",
        "Mnoho lidí řeklo, že děti věčně řádí, čtyři děvčata přijdou, řízek měl řadu věcí, někdo řekl něco, žena přišla, čeledín řídil řeku, bída řídká, dědeček řekl, žárlivý řízek",
        "Čez šumo že šla je žena.",
        "Šola je šla.",
        "Zażółć gęślą jaźń",
        "Pan Tadeusz, czyli ostatni zajazd na Litwie. Księga pierwsza: Gospodarstwo. W tym lesie rosły stare dęby i jodły, a w dali szumiała rzeka.",
        "Kdysi dávno žil v malé vesnici starý mlynář, který měl tři syny. Nejstarší byl silný, prostřední chytrý a nejmladší dobrý.",
        "Bola raz jedna stará mama, ktorá žila v malej dedine pod horami. Každé ráno vstávala skoro a chodila k studni po vodu.",
        "Az ember tragédiája első színe a mennyben játszódik; Ádám és Éva kiűzetik a paradicsomból, és elindulnak a világba.",
        "Nekoč je živel v majhni vasi ubog kmet, ki je imel tri hčere. Najmlajša je bila najlepša in najboljša izmed vseh.",
        "Jednom davno živjela je u malom selu siromašna udovica koja je imala tri sina. Najmlađi je bio najbolji i najljepši.",
        "Ona szła przez las i śpiewała cicho. Wiatr poruszał liśćmi, a księżyc świecił jasno nad łąką.",
        "Dlouho se nemohl rozhodnout, jestli má jít domů, nebo zůstat v hospodě. Venku pršelo a byla tma.",
        "Gdy się obudził, słońce stało już wysoko. Wstał, umył się zimną wodą i poszedł na śniadanie do kuchni.",
        "Őszi esők után a kertben megjelentek a gombák, a gyerekek pedig kosárral indultak az erdőbe.",
        "Ťažko sa mu žilo, ale nikdy sa nesťažoval. Ráno vstával o piatej a večer sa vracal unavený.",
        "Škoda, že už nie je tu. Šťastie nám neprialo. Ľudia hovoria, že to bol dobrý človek.",
    )

    private val western = listOf(
        "Test¹ test² test³ done.",
        "The king¹ spoke to the queen² and the duke³.",
        "Voir Dieu¹ et roi³",
        "Cost: £5, see note¹ and note³.",
        "¿Dónde está?",
        "Größe",
        "naïve café",
        "Voilà un été naïf, Zürich, Straße € and “quoted”",
        "Le cœur de ma sœur est une œuvre. Œdipe et l’œil, le bœuf, cœur, œuvres, sœurs: où l’été était fêté à Noël.",
        "Cœur. Sœur.",
        "Die Größe der Äpfel, Müller und Möbel überraschte: Straße, Fußball, Mädchen, schön, für, über, 5 m³ Wasser und 2 m³ Sand.",
        "El niño comió piñata en España; ¿cómo estás? ¡Qué canción! Mañana será otro día, señor.",
        "Blåbærsyltetøy på øya; sjøen er kald, æbler og øl, Håkon spiser grøt, Åse og Ærlig går på tur.",
        "être forêt œuvre",
        "hænder mælk kærlighed",
        "søster brød",
        "søster brød og æbler, øl og røde bær, grøn skøn",
        "não está pronúncia coração, você é mãe, avô, avó, põe, mês, pé, só, também, irmã",
        "ação, informação, estação, são, mão, pão, côr, dêem, três, até",
        "½ cup ¾ cup ¼ ® ©",
        "x ± y, ± z ® Ça",
        "¼ tsp salt, ¾ tsp sugar ¼ ¾",
        "± 2 and ± 3 ® ¶",
        "© 2020 Foo ® Bar ¶ 3",
        "Add 1¼ cups flour and 3¾ cups milk, then 2½ eggs.",
        "Il était déjà là, à côté.",
        "¡Hola! ¿Qué tal? Cuesta £5 y £10.",
        "¡Ayuda! ¡Vamos! £20 ¬ a b",
        "¿Cómo estás? ¿Qué pasa aquí? Sí, claro.",
        "Le général était fâché, l'été dernier, après la fête, où l'élève étudia les idées reçues, très élégantes, d'été en été. Voir Dieu¹ et le roi³ puis la fin¶ des idées.",
        "¼¾",
        "¹³",
        "±¹",
        "¶¶",
        " ¼¾ ",
        "Voir ¹³ et ±¹ puis ¶¶ ici",
        "a¬b c¬d",
        "a¡b £x c¬d",
        "a¡b £x c¬d e¬f",
        "a¿b c¿d",
        "Mädchen ä¼¾ ä¼¾ ô¼¾",
        "Der Käse kostet 3¼ und 4¾, Mädchen häufig ä¼¾.",
        "Le côté ô¼¾ du pôle ô¼¾ ô¼¾",
        "Brand® Test",
        "Voilà",
        "Il était une fois une petite fille qui habitait près de la forêt, et sa mère lui dit: « Va chez ta grand-mère. »",
        "Ich möchte gern wissen, wie viele Äpfel für das Mädchen übrig bleiben, bevor wir nach Köln fahren.",
        "La niña se comió la piñata y después fue a la escuela con su hermano más pequeño; estaba muy contenta.",
        "Jeg har aldrig set noget så smukt som de røde blomster på engen bag huset, sagde pigen.",
        "Hon gick över bron och såg att älven var frusen, så hon vände tillbaka hem till mamma.",
        "Mikä ihana päivä! Käyn kylässä ja syön äidin keittämää keittoa, sanoi tyttö.",
        "Il ragazzo andò a città però non trovò niente, così tornò a casa più tardi.",
        "A criança ficou feliz porque a avó contou histórias de coração, mãe, irmão e ação.",
        "Café crème et croissant, s'il vous plaît, déjà été préparé à côté.",
        "Ångström Östergötland Malmö Åre Ørsted Æble",
        "Il était une fois un petit garçon qui vivait près d'une forêt. Chaque été, il allait cueillir des fraises avec sa grand-mère.",
        "Es war einmal ein kleines Mädchen, das wohnte am Rande eines großen Waldes. Jeden Morgen ging es hinaus und pflückte Blumen für die Mutter.",
        "Había una vez un niño que vivía en un pueblo pequeño. Todos los días caminaba hasta la escuela por el camino del río.",
        "Det var engang en lille pige, som boede ved skoven. Hun plejede at gå tur hver søndag med sin hund.",
        "Det var en gång en liten flicka som bodde vid skogen. Hon brukade gå på promenad varje söndag med sin hund.",
        "Olipa kerran pieni tyttö, joka asui metsän laidalla. Hän kävi joka sunnuntai kävelyllä koiransa kanssa.",
        "Era uma vez uma menina que morava perto da floresta. Todos os dias ela ia à escola e voltava para casa à tarde.",
        "C'era una volta un bambino che abitava vicino al bosco. Ogni giorno andava a scuola e tornava a casa la sera.",
        "Er was eens een klein meisje dat in de buurt van het bos woonde. Elke zondag ging ze wandelen met haar hond.",
        "Það var einu sinni lítil stúlka sem bjó nálægt skóginum. Hún fór í göngutúr með hundinn sinn á hverjum sunnudegi.",
        "Café, crème brûlée, façade, déjà vu, jalapeño, über, naïve, fiancée, smörgåsbord, coöperation.",
        "Dear Sir, I enclose the report¹ and the note² as agreed; see also the price list³ (£12 or €15, 20°C).",
        "Hotel Königsallee – Zimmer ab 89 €, Frühstück inklusive. Geöffnet täglich von 7 bis 22 Uhr; Eintritt frei für Kinder.",
        "Müller & Söhne GmbH, Straße des 17. Juni 12, 10623 Berlin. Öffnungszeiten: Mo–Fr 9–18 Uhr.",
        "Œuvre œuvre cœur sœur œil bœuf ".repeat(300),
        "Kafé Åse Ærø Øl ".repeat(500),
    )

    // Round 4: Western languages whose accents read as clean Central European letters in 1250 (ò = ň, ï = ď, û = ű, ê = ę).
    private val catalan = listOf(
        "Sòc a casa, però demà tornaré a la ciutat per veure els meus pares i la meva germana.",
        "La mare va comprar una còpia del llibre i la va deixar a la taula de la cuina.",
        "Aquest producte és tòxic i no s'ha de tocar sense guants, ni amb les mans ni amb els dits.",
        "El col·legi de la nostra ciutat va celebrar una festa per a tots els nens del barri.",
        "Té una il·lusió enorme per viatjar a l'estranger l'any que ve, i ja ha comprat el bitllet.",
        "Això és una mostra de coratge: ningú no ho hauria fet així, i ho sé de debò.",
        "El poeta va escriure un poema sobre la mar, el vent i la nostàlgia dels dies d'infantesa.",
        "Què fas aquí? Tinc fam, vull dinar aviat i després anar a passejar per la platja amb la Maria.",
        "Els veïns del poble, ja grans, mengen raïm i parlen de l'heroïna de la novel·la.",
        "A la plaça hi havia una cançó, un violí i una gran alegria; la gent ballava sota l'alçada dels fanals.",
        "La veïna del segon pis va dir que l'ascensor no funciona des de dimarts, i que ningú no el vindrà a arreglar.",
        "Vaig llegir l'article d'aquest diari: parla de la ciència, de l'economia i de la història del país, i m'ha agradat molt.",
        "Sòc de Barcelona i tinc fam. Tòxic, còpia, sòl, mòbil, pròxim, també, això, només, òptim, còmode, òbvia.",
    )

    private val french = listOf(
        "Il est sûr que le fruit est mûr, et le mur du jardin est déjà couvert de lierre.",
        "Le fantôme est apparu dans la forêt, près du château, et la reine a pâli de surprise.",
        "Noël approche et l'hôtel du coin a déjà décoré sa fenêtre avec des étoiles et des guirlandes.",
        "Le maître a dit que la rêverie est une qualité, mais qu'il faut aussi savoir être prêt à agir.",
        "Elle a été reçue au concert de l'île, où l'on joue des chansons de Noël pendant l'été.",
        "L'égoïste aïeul et l'héroïne ambiguë se sont retrouvés à Saint-Maïeul, près d'Haïti.",
        "Garçon, un café s'il vous plaît, et une glace à la fraise; ça ira très bien pour le déjeuner.",
        "Le cœur de la sœur est plein d'amour, et son œil brille quand elle voit les œuvres du maître.",
        "Âgé de dix ans, l'enfant mûr pour son âge aimait les fêtes, les crêpes et les châteaux de sable sur la côte.",
        "Nous nous sommes rencontrés il y a longtemps; tu étais déjà sûr de toi, et moi je restais prudent et réfléchi.",
        "Je suis sûr que c'est mûr. Il est sûr de lui, sûrement, mais le mûrier n'est pas sûr.",
    )

    private val portuguese = listOf(
        "Você sabe que ela não vem hoje, mas ele disse que também não quer esperar mais.",
        "O avô lê o jornal todas as manhãs, enquanto a avó prepara o café e o pão na cozinha.",
        "Eles têm três filhos e vivem numa casa pequena perto do mar; a vida é simples mas feliz.",
        "A educação é a base de uma sociedade justa, e a informação deve chegar a todas as pessoas.",
        "Ele pôs o chapéu e saiu pela porta, sem dizer uma palavra aos que ficaram na sala.",
        "Fomos ao mercado comprar maçãs, limões, feijão e arroz, e voltámos para casa já de noite.",
        "A criança disse que viu o pássaro no jardim; a mãe sorriu e respondeu que também o tinha visto.",
        "Você é muito gentil, mas eu prefiro ficar aqui; amanhã vê se vens cedo, que eu vou estar à espera.",
        "Os pensamentos dela voavam longe, para as montanhas e os rios da sua terra, onde passou a infância.",
        "O que ele vê e o que ela lê, você crê? Não sei, você pode ver, ela lê e ele vê.",
    )

    // Cedilla ş ţ: the forms both Windows-1250 and Latin-2 have (comma-below ș ț are in neither).
    private val romanian = listOf(
        "Mă duc acasă, pentru că este târziu, iar mama mă aşteaptă cu masa pregătită.",
        "Fiecare om are dreptul la viaţă, la libertate şi la siguranţa persoanei sale.",
        "Ţara noastră are munţi înalţi, câmpii întinse şi râuri limpezi care curg spre mare.",
        "Copilul a găsit o carte veche în pod şi a citit-o în fiecare seară, până când a învăţat-o pe de rost.",
        "Dimineaţa m-am trezit devreme, am băut o cafea şi am ieşit în grădină să văd florile.",
        "Într-o zi, un băiat sărac a plecat în lume să-şi caute norocul, dar n-a găsit decât drumuri lungi şi păduri adânci.",
        "Casa bunicii este la marginea satului, lângă pădure, şi acolo mergem în fiecare vară.",
        "Să nu uităm că învăţătura este lumina minţii, iar răbdarea este cheia succesului în viaţă.",
        "Au venit mulţi oaspeţi la nuntă, şi toţi au mâncat, au băut şi au dansat până în zori.",
        "Ştiu că nu pot schimba trecutul, dar pot alege cum să-mi trăiesc viitorul, cu inima deschisă şi mintea limpede.",
        "Ştiu că ţara are râuri. Într-o lună, în ţară, mă întorc, şi după aceea ţin minte.",
    )

    // Icelandic: ð þ ý æ ö sit on 0xF0 0xFE 0xFD 0xE6 0xF6 in Windows-1252, and Windows-1250 reads the same bytes as đ ţ ý ć ö.
    private val icelandic = listOf(
        "Það var einu sinni gamall maður sem bjó einn í litlum bæ við sjóinn. Hann átti engan hund og engan kött, en á hverjum morgni gekk hann niður að bryggjunni og horfði á bátana koma að landi með aflann sinn. Börnin í þorpinu þekktu hann vel, því hann sagði þeim sögur af þeim tíma þegar hann var ungur og sigldi um öll heimsins höf. Þau hlustuðu af athygli og spurðu hann um stormana, um fiskana og um löndin sem hann hafði séð. Þegar kvöldið kom fór hann heim, kveikti á kertinu og las í gömlu bókinni sinni þar til svefninn sótti á hann.",
        "Ísland er eyja í Norður-Atlantshafi, á milli Evrópu og Norður-Ameríku. Landið er þekkt fyrir eldfjöll, jökla, heita hveri og fossa sem falla fram af háum klettum. Þar búa um það bil þrjú hundruð og sjötíu þúsund manns, flestir á suðvesturhorninu, í Reykjavík og nágrenni. Á sumrin er sólin á lofti nánast allan sólarhringinn, en á veturna er dimmt og kalt og norðurljósin dansa á himninum. Íslenskan er töluð af öllum landsmönnum og hefur lítið breyst frá því að fyrstu landnámsmennirnir komu hingað fyrir meira en þúsund árum, svo að nútímamaður getur enn lesið fornar sögur án mikillar fyrirhafnar.",
        "Eftir langan dag í vinnunni kom Þórður heim, þreyttur og svangur. Hann hengdi upp úlpuna sína, fór úr skónum og settist við eldhúsborðið þar sem konan hans hafði lagt fram heitan fisk og kartöflur. Þau ræddu um daginn og veginn, um veðrið, um verðið á mjólk og um það hvort þau ættu að fara austur í sveit um helgina til að heimsækja foreldra hans. Úti var farið að snjóa og vindurinn blés hressilega um húsið, svo þeim þótti notalegt að sitja inni, drekka kaffi og hlusta á útvarpið, þótt báðum væri ljóst að þau yrðu að moka bílinn út úr skaflinum í býtið morguninn eftir.",
        "Maðurinn bað konuna að ræða við sig um hæð hússins og gæði timbursins. Hann sagði að hann hefði safnað bæði viði og torfi í hlöðuna og að hann ætti nóg handa öllum. Hann ræddi við hana lengi um verðið og um hvernig best væri að skipta jörðinni milli sonanna. Bróðir hans, sem bjó við hliðina, kom og bað hann að flýta sér, því að veðrið versnaði og skeiðið var að lokast. Þau gengu saman niður að ánni og ræddu um gæði landsins, um fæðið í sveitinni og um sæðið sem sáð var á vorin.",
        "Gæðaeftirlit hússins var í höndum Aðalsteins, sem hafði unnið við byggingar í mörg ár. Hann ræddi við smiðina um hæð veggjanna, um gæði steypunnar og um hvað yrði gert við þakið. Bæði steypan og viðurinn voru af bestu gerð, og hann sagði að húsið stæði í hundrað ár. Eftir hádegið bað hann alla að koma saman við hliðið, þar sem hann afhenti þeim laun og þakkaði fyrir vel unnið verk.",
        "Hann bað hana að fæða hundinn og gefa honum vatn, því að hann yrði að fara að heiman snemma. Hæðin við bæinn var hvít af frosti og bóndinn, sem hafði aldrei kvartað, sagði að veðrið væri verra en í fyrra. Hann gekk niður að læknum og kom aftur með skeið af hunangi handa barninu. Allir ræddu um að veturinn yrði langur, og að bæði fé og hross þyrftu meira hey en þau höfðu safnað.",
        "Hann bað hana að fæða hundinn og gefa honum vatn, því að hann yrði að fara að heiman snemma. Hæðin við bæinn var hvít af frosti og bóndinn sagði að veðrið væri verra.",
        "Þórður og Ásta fóru út í göngutúr á sunnudaginn, yfir brúna og upp að vatninu þar sem svanirnir synda.",
    )

    private val cases: List<Case> = buildList {
        for (t in central) {
            add(Case(t, "1250"))
            add(Case(t, "8859-2"))
        }
        for (t in western + catalan + french + portuguese + icelandic) add(Case(t, "1252"))
        // Chunks of a few hundred to a few thousand letters, as a whole file would be: every window of three to seven sentences.
        for (group in listOf(catalan, french, portuguese)) for (n in 3..7) for (from in group.indices step 2) {
            if (from + n <= group.size) add(Case(group.subList(from, from + n).joinToString(" "), "1252"))
        }
        for (group in listOf(catalan, french, portuguese)) add(Case((group + group + group).joinToString(" "), "1252"))
        for (t in romanian) {
            add(Case(t, "1250"))
            add(Case(t, "8859-2"))
        }
        add(Case("ž.", "8859-2", chosen = "¾.")) // one letter, a sign in Latin-1 and the same letter in Latin-2 and 1250: undecidable (QA-BUG-2104)
        add(Case("Książka jest bardzo dobra. Brand\u00AE łączy ludzi.", "1250")) // a trademark sign has no Latin-2 byte
    }

    @Test
    fun `every sentence of the corpus decodes as the code page it was written in`() {
        val wrong = cases.mapNotNull { case ->
            val got = decodeDocument(TestCodePages.encode(case.text, case.encoding))
            if (got == case.chosen) null else "${case.encoding}: ${case.text.take(60)} -> ${got.take(60)}"
        }
        assertTrue(wrong.isEmpty(), "${wrong.size} of ${cases.size} wrong:\n" + wrong.joinToString("\n"))
    }

    @Test
    fun `a clean text scores nothing and each oddity costs`() {
        assertEquals(0.0, latinScore("Dobrý den, děkuji.", centralEurope = true))
        assertEquals(-12.0, latinScore("\u0081", centralEurope = false)) // a byte the page leaves empty
        assertTrue(latinScore("a¿b", centralEurope = false) < latinScore("note¹ here", centralEurope = false)) // a sign inside a word costs more than a mark after one
        assertTrue(latinScore("Dìkuji", centralEurope = false) < latinScore("Děkuji", centralEurope = true)) // an Italian grave letter inside a word
    }

    @Test
    fun `a single accented Western letter and a tie stay Windows-1252`() {
        assertEquals(1252, guessLatinCodePage(byteArrayOf('c'.code.toByte(), 0xE9.toByte())))
        assertEquals(1252, guessLatinCodePage(byteArrayOf(0xE9.toByte())))
    }
}
