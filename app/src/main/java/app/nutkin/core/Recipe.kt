package app.nutkin.core

/** Une étape à suivre, avec la seconde de la vidéo où elle est dite quand on la connaît. */
data class RecipeStep(val text: String, val seconds: Int? = null)

data class Recipe(val ingredients: List<String>, val steps: List<RecipeStep>)

/**
 * La recette d'une vidéo, tirée de sa légende et de ce qui est dit, sans IA. Rend null quand ce n'est pas une recette.
 * Mêmes règles sur iPhone (NutkinCore/Recipe.swift).
 */
object RecipeParser {

    private val recipeWords = Regex(
        "\\b(recette|recettes|recipe|recipes|receta|ricetta|receita|ingredients?|ingredientes|ingredienti|cuisine maison|homemade|fait maison|" +
            "preheat|prechauff\\w*|recettefacile|easyrecipe|foodrecipe|cooking|mealprep|dessertrecipe)\\b",
    )
    private val ingredientHeader = Regex("(?iu)^(ingr[ée]dients?|ingredienti|ingredientes|il (?:vous|te) faut|you(?:'ll| will)? need|what you need|pour la (?:p[âa]te|sauce|cr[èe]me|garniture)|for the (?:dough|sauce|cream|filling))\\b\\s*(?:\\([^)]*\\)|pour [^:]*|for [^:]*)?\\s*:?\\s*")
    private val stepHeader = Regex("(?iu)^(pr[ée]paration|[ée]tapes?|la recette|instructions?|method|steps?|directions?|preparazione|procedimento|preparaci[oó]n|modo de preparo|how to(?: make it)?)\\b\\s*:?\\s*")

    private const val AMOUNT = "(?:\\d+(?:[.,/]\\d+)?|½|¼|¾|⅓|⅔)"
    private const val UNIT = "(?:g|gr|grammes?|grams?|kg|mg|ml|cl|dl|l|litres?|liters?|oz|ounces?|lbs?|pounds?|cups?|tasses?|c\\.? ?à ?[sc]\\.?|càs|càc|cas|cac|cs|cc|tbsp|tsp|tablespoons?|teaspoons?|" +
        "cuill[eè]res?(?: à (?:soupe|caf[ée]))?|pinc[ée]es?|pinch|sachets?|gousses?|cloves?|tranches?|slices?|bo[iî]tes?|cans?|verres?|poign[ée]es?|handfuls?|sticks?)"
    private val quantityLine = Regex("(?iu)^(?:$AMOUNT\\s*$UNIT(?![\\p{L}])|$AMOUNT\\s+\\p{L}|(?:une?|a|an|half a|quelques|some) $UNIT(?![\\p{L}]))")
    private val spokenQuantity = Regex(
        "(?iu)(?<![\\p{L}\\d])((?:$AMOUNT|one|two|three|four|five|six|half a|a|an|une?|deux|trois|quatre|cinq|six|quelques)\\s?$UNIT(?![\\p{L}])(?:\\s+(?:of|de|d'|d’|di))?(?:\\s*(?!(?:and|then|in|into|to|et|puis|dans|on|with|avec|for|pour|until)\\b)[\\p{L}'’-]{2,20}){1,3})",
    )
    private val spokenCountable = Regex(
        "(?iu)(?<![\\p{L}\\d])((?:\\d{1,2}|one|two|three|four|five|six|une?|deux|trois|quatre|cinq) (?:large |big |small |gros |petits? )?(?:eggs?|œufs?|oeufs?|egg yolks?|jaunes d'œufs?|onions?|oignons?|tomatoes|tomates?|potatoes|pommes de terre|carrots?|carottes?|lemons?|citrons?|limes?|bananas?|bananes?|avocados?|avocats?|courgettes?|zucchinis?|peppers?|poivrons?|shallots?|[ée]chalotes?|apples?|pommes?|chicken breasts?|blancs de poulet))(?![\\p{L}])",
    )
    private val cookingVerb = Regex(
        "\\b(add|adding|mix|stir|whisk|bake|cook|fry|saute|boil|simmer|pour|chop|slice|dice|season|melt|knead|roll out|serve|preheat|combine|fold in|spread|sprinkle|drizzle|marinate|grill|roast|blend|mince|crack|toss|coat|refrigerate|chill|" +
            "ajoute[rz]?|melange[rz]?|mets|mettez|verse[rz]?|cuire|cuisez|fais|faites|coupe[rz]?|emince[rz]?|assaisonne[rz]?|enfourne[rz]?|laisse[rz]?|fouette[rz]?|petri\\w*|etale[rz]?|sers|servez|chauffe[rz]?|prechauffe[rz]?|rape[rz]?|incorpore[rz]?|" +
            "aggiung\\w*|mescola\\w*|cuoc\\w*|inforna\\w*|versa\\w*|taglia\\w*|anad\\w*|mezcla\\w*|hornea\\w*|cocina\\w*)\\b",
    )
    private val leading = Regex("^[^\\p{L}\\p{N}½¼¾⅓⅔]+")
    private val numbering = Regex("^(?:\\d{1,2}\\s*[.)\\]]\\s+|[0-9]\\uFE0F?\\u20E3\\s*|(?:[ée]tape|step)\\s*\\d+\\s*[:.\\-]?\\s*)", RegexOption.IGNORE_CASE)

    private fun tidy(s: String): String = s.substringBefore('#').replace(leading, "").trim().trimEnd(',', ';', '-', '–', ':')

    fun parse(title: String, caption: String, transcript: String): Recipe? {
        val timed = Transcript.parse(transcript)
        val spokenText = timed.joinToString(" ") { it.text }
        val folded = TextFold.fold("$title $caption $spokenText")

        val ingredients = ArrayList<String>()
        val steps = ArrayList<RecipeStep>()
        var section = 0 // 0 : rien, 1 : ingrédients, 2 : étapes
        val body = if (caption.isNotBlank()) caption else title
        // une légende sur une ligne (« 🥚 2 œufs • 200 g de farine ») : les puces la découpent
        val lines = body.split('\n').flatMap { it.split(Regex("\\s+[•▪◦●|]\\s+|(?<=\\s)(?=[0-9]\\uFE0F?\\u20E3)")) }
        for (raw in lines) {
            var line = raw.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) { section = 0; continue }
            val bare = line.replace(leading, "")
            val ih = ingredientHeader.find(bare)
            val sh = stepHeader.find(bare)
            if (ih != null) { section = 1; line = bare.substring(ih.range.last + 1) }
            else if (sh != null) { section = 2; line = bare.substring(sh.range.last + 1) }
            val clean = tidy(line)
            if (clean.length < 2) continue
            when {
                section == 1 -> {
                    // « Ingrédients : farine, œufs, lait »
                    val parts = if (ih != null && clean.count { it == ',' } >= 2) clean.split(',').map { tidy(it) } else listOf(clean)
                    for (p in parts) {
                        if (p.length > 90) { section = 2; steps += RecipeStep(p) } else if (p.length >= 2) ingredients += p
                    }
                }
                section == 2 -> steps += RecipeStep(tidy(clean.replace(numbering, "")))
                quantityLine.containsMatchIn(clean) && clean.length <= 90 -> ingredients += clean
                numbering.containsMatchIn(raw.replace(leading, "")) && cookingVerb.containsMatchIn(TextFold.fold(clean)) -> steps += RecipeStep(tidy(clean.replace(numbering, "")))
            }
        }

        if (ingredients.size < 2) {
            val found = (spokenQuantity.findAll(spokenText) + spokenCountable.findAll(spokenText)).map { it.groupValues[1].trim() }
            for (f in found) if (ingredients.none { TextFold.fold(it) == TextFold.fold(f) }) ingredients += f
        }
        if (steps.size < 2) {
            val spoken = timed.filter { it.seconds >= 0 }.flatMap { l ->
                l.text.split(Regex("(?<=[.!?])\\s+")).map { RecipeStep(it.trim(), l.seconds) }
            }.filter { it.text.length >= 8 && cookingVerb.containsMatchIn(TextFold.fold(it.text)) }
            if (spoken.isNotEmpty()) { steps.clear(); steps += spoken }
        } else {
            // les étapes écrites retrouvent leur moment dans la vidéo quand elles sont aussi dites
            for (i in steps.indices) steps[i] = steps[i].copy(seconds = momentOf(steps[i].text, timed))
        }

        val cooking = recipeWords.containsMatchIn(folded) || (ingredients.size >= 3 && steps.size >= 2)
        if (!cooking || (ingredients.size < 2 && steps.size < 3)) return null
        return Recipe(ingredients.distinct().take(40), steps.filter { it.text.length >= 3 }.take(30))
    }

    /** La phrase dite qui ressemble le plus à cette étape écrite (au moins la moitié de ses mots). */
    private fun momentOf(step: String, timed: List<TimedLine>): Int? {
        val words = FuzzySearch.words(step).filter { it.length >= 4 }.toSet()
        if (words.size < 2) return null
        val best = timed.filter { it.seconds >= 0 }.maxByOrNull { l -> FuzzySearch.words(l.text).count { it in words } } ?: return null
        return best.seconds.takeIf { FuzzySearch.words(best.text).count { it in words } * 2 >= words.size }
    }
}
