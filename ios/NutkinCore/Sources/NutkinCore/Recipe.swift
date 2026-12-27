import Foundation

/// Une étape à suivre, avec la seconde de la vidéo où elle est dite quand on la connaît.
public struct RecipeStep: Equatable, Sendable {
    public var text: String
    public var seconds: Int?
    public init(_ text: String, _ seconds: Int? = nil) { self.text = text; self.seconds = seconds }
}

public struct Recipe: Equatable, Sendable {
    public var ingredients: [String]
    public var steps: [RecipeStep]
}

/// La recette d'une vidéo, tirée de sa légende et de ce qui est dit, sans IA. Mêmes règles que Recipe.kt (Android).
public enum RecipeParser {
    private static let recipeWords = Rx(#"\b(recette|recettes|recipe|recipes|receta|ricetta|receita|ingredients?|ingredientes|ingredienti|cuisine maison|homemade|fait maison|"# +
        #"preheat|prechauff\w*|recettefacile|easyrecipe|foodrecipe|cooking|mealprep|dessertrecipe)\b"#)
    private static let ingredientHeader = Rx(#"(?i)^(ingr[ée]dients?|ingredienti|ingredientes|il (?:vous|te) faut|you(?:'ll| will)? need|what you need|pour la (?:p[âa]te|sauce|cr[èe]me|garniture)|for the (?:dough|sauce|cream|filling))\b\s*(?:\([^)]*\)|pour [^:]*|for [^:]*)?\s*:?\s*"#)
    private static let stepHeader = Rx(#"(?i)^(pr[ée]paration|[ée]tapes?|la recette|instructions?|method|steps?|directions?|preparazione|procedimento|preparaci[oó]n|modo de preparo|how to(?: make it)?)\b\s*:?\s*"#)

    private static let amount = #"(?:\d+(?:[.,/]\d+)?|½|¼|¾|⅓|⅔)"#
    private static let unit = #"(?:g|gr|grammes?|grams?|kg|mg|ml|cl|dl|l|litres?|liters?|oz|ounces?|lbs?|pounds?|cups?|tasses?|c\.? ?à ?[sc]\.?|càs|càc|cas|cac|cs|cc|tbsp|tsp|tablespoons?|teaspoons?|"# +
        #"cuill[eè]res?(?: à (?:soupe|caf[ée]))?|pinc[ée]es?|pinch|sachets?|gousses?|cloves?|tranches?|slices?|bo[iî]tes?|cans?|verres?|poign[ée]es?|handfuls?|sticks?)"#
    private static let quantityLine = Rx("(?i)^(?:\(amount)\\s*\(unit)(?![\\p{L}])|\(amount)\\s+\\p{L}|(?:une?|a|an|half a|quelques|some) \(unit)(?![\\p{L}]))")
    private static let spokenQuantity = Rx("(?i)(?<![\\p{L}\\d])((?:\(amount)|one|two|three|four|five|six|half a|a|an|une?|deux|trois|quatre|cinq|six|quelques)\\s?\(unit)(?![\\p{L}])(?:\\s+(?:of|de|d'|d’|di))?(?:\\s*(?!(?:and|then|in|into|to|et|puis|dans|on|with|avec|for|pour|until)\\b)[\\p{L}'’-]{2,20}){1,3})")
    private static let spokenCountable = Rx(#"(?i)(?<![\p{L}\d])((?:\d{1,2}|one|two|three|four|five|six|une?|deux|trois|quatre|cinq) (?:large |big |small |gros |petits? )?(?:eggs?|œufs?|oeufs?|egg yolks?|jaunes d'œufs?|onions?|oignons?|tomatoes|tomates?|potatoes|pommes de terre|carrots?|carottes?|lemons?|citrons?|limes?|bananas?|bananes?|avocados?|avocats?|courgettes?|zucchinis?|peppers?|poivrons?|shallots?|[ée]chalotes?|apples?|pommes?|chicken breasts?|blancs de poulet))(?![\p{L}])"#)
    private static let cookingVerb = Rx(#"\b(add|adding|mix|stir|whisk|bake|cook|fry|saute|boil|simmer|pour|chop|slice|dice|season|melt|knead|roll out|serve|preheat|combine|fold in|spread|sprinkle|drizzle|marinate|grill|roast|blend|mince|crack|toss|coat|refrigerate|chill|"# +
        #"ajoute[rz]?|melange[rz]?|mets|mettez|verse[rz]?|cuire|cuisez|fais|faites|coupe[rz]?|emince[rz]?|assaisonne[rz]?|enfourne[rz]?|laisse[rz]?|fouette[rz]?|petri\w*|etale[rz]?|sers|servez|chauffe[rz]?|prechauffe[rz]?|rape[rz]?|incorpore[rz]?|"# +
        #"aggiung\w*|mescola\w*|cuoc\w*|inforna\w*|versa\w*|taglia\w*|anad\w*|mezcla\w*|hornea\w*|cocina\w*)\b"#)
    private static let leading = Rx(#"^[^\p{L}\p{N}½¼¾⅓⅔]+"#)
    private static let numbering = Rx(#"(?i)^(?:\d{1,2}\s*[.)\]]\s+|[0-9]\uFE0F?\u20E3\s*|(?:[ée]tape|step)\s*\d+\s*[:.\-]?\s*)"#)
    private static let inlineBullets = Rx(#"\s+[•▪◦●|]\s+|(?<=\s)(?=[0-9]\uFE0F?\u20E3)"#)
    private static let sentenceEnd = Rx(#"(?<=[.!?])\s+"#)

    private static func tidy(_ s: String) -> String {
        var t = String(s.prefix { $0 != "#" })
        t = leading.replacingFirst(t).trimmingCharacters(in: .whitespaces)
        while let l = t.last, ",;-–:".contains(l) { t.removeLast() }
        return t
    }

    public static func parse(title: String, caption: String, transcript: String) -> Recipe? {
        let timed = Transcript.parse(transcript)
        let spokenText = timed.map(\.text).joined(separator: " ")
        let folded = TextFold.fold("\(title) \(caption) \(spokenText)")

        var ingredients: [String] = []
        var steps: [RecipeStep] = []
        var section = 0 // 0 : rien, 1 : ingrédients, 2 : étapes
        let body = caption.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? title : caption
        // une légende sur une ligne (« 🥚 2 œufs • 200 g de farine ») : les puces la découpent
        for raw in body.components(separatedBy: "\n").flatMap({ inlineBullets.split($0) }) {
            var line = raw.trimmingCharacters(in: .whitespaces)
            if line.isEmpty { continue }
            if line.hasPrefix("#") { section = 0; continue }
            let bare = leading.replacingFirst(line)
            let ih = ingredientHeader.find(bare)
            let sh = stepHeader.find(bare)
            if let ih { section = 1; line = bare.sub(from: ih.end) }
            else if let sh { section = 2; line = bare.sub(from: sh.end) }
            let clean = tidy(line)
            if clean.u16 < 2 { continue }
            if section == 1 {
                // « Ingrédients : farine, œufs, lait »
                let parts = ih != nil && clean.filter({ $0 == "," }).count >= 2 ? clean.components(separatedBy: ",").map(tidy) : [clean]
                for p in parts {
                    if p.u16 > 90 { section = 2; steps.append(RecipeStep(p)) } else if p.u16 >= 2 { ingredients.append(p) }
                }
            } else if section == 2 {
                steps.append(RecipeStep(tidy(numbering.replacingFirst(clean))))
            } else if quantityLine.contains(clean), clean.u16 <= 90 {
                ingredients.append(clean)
            } else if numbering.contains(leading.replacingFirst(raw)), cookingVerb.contains(TextFold.fold(clean)) {
                steps.append(RecipeStep(tidy(numbering.replacingFirst(clean))))
            }
        }

        if ingredients.count < 2 {
            let found = (spokenQuantity.all(spokenText) + spokenCountable.all(spokenText)).map { $0.group(1).trimmingCharacters(in: .whitespaces) }
            for f in found where !ingredients.contains(where: { TextFold.fold($0) == TextFold.fold(f) }) { ingredients.append(f) }
        }
        if steps.count < 2 {
            let spoken = timed.filter { $0.seconds >= 0 }.flatMap { l in
                sentenceEnd.split(l.text).map { RecipeStep($0.trimmingCharacters(in: .whitespaces), l.seconds) }
            }.filter { $0.text.u16 >= 8 && cookingVerb.contains(TextFold.fold($0.text)) }
            if !spoken.isEmpty { steps = spoken }
        } else {
            // les étapes écrites retrouvent leur moment dans la vidéo quand elles sont aussi dites
            for i in steps.indices { steps[i].seconds = moment(of: steps[i].text, in: timed) }
        }

        let cooking = recipeWords.contains(folded) || (ingredients.count >= 3 && steps.count >= 2)
        if !cooking || (ingredients.count < 2 && steps.count < 3) { return nil }
        var seen = Set<String>()
        return Recipe(ingredients: Array(ingredients.filter { seen.insert($0).inserted }.prefix(40)),
                      steps: Array(steps.filter { $0.text.u16 >= 3 }.prefix(30)))
    }

    /// La phrase dite qui ressemble le plus à cette étape écrite (au moins la moitié de ses mots).
    private static func moment(of step: String, in timed: [TimedLine]) -> Int? {
        let words = Set(FuzzySearch.words(step).filter { $0.u16 >= 4 })
        if words.count < 2 { return nil }
        var best: (seconds: Int, hits: Int)?
        for l in timed where l.seconds >= 0 {
            let hits = FuzzySearch.words(l.text).filter { words.contains($0) }.count
            if hits > (best?.hits ?? -1) { best = (l.seconds, hits) }
        }
        return best.flatMap { $0.hits * 2 >= words.count ? $0.seconds : nil }
    }
}
