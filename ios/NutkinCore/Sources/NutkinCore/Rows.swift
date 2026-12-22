/// Combien de cases par rangée, sans jamais en laisser une seule en bas : 4 → 2+2, 7 → 3+2+2.
public enum Rows {
    public static func balanced(_ count: Int, max perRow: Int = 3) -> [Range<Int>] {
        guard count > 0, perRow > 0 else { return [] }
        let rows = (count + perRow - 1) / perRow
        var start = 0
        return (0..<rows).map { r in
            let size = count / rows + (r < count % rows ? 1 : 0)
            defer { start += size }
            return start..<(start + size)
        }
    }
}
