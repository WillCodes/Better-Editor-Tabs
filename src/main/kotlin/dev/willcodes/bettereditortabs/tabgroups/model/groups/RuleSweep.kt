package dev.willcodes.bettereditortabs.tabgroups.model.groups

/** The files of one split that a sweep moves into [group], in the order they take there. */
class RuleBatch<F>(val group: TabGroup, val files: List<F>)

/**
 * Which group each of a split's ungrouped tabs goes into when the rules are applied to the open tabs on demand. Pure.
 *
 * The answer is the one that opening the files one by one, in the order given, would produce: each file goes to the first group
 * whose rule matches it ([RuleMatching.firstMatch]), the split's groups in strip order first, then the project's other groups in
 * creation order. A group of the second kind that takes a file gets an instance in the split, and a new instance stands after every
 * other group of the split, so from then on it is checked as the last of the split's own groups, before the remaining other groups.
 * That can change the winner for a later file that two groups without an instance would both take, which is why the files are
 * planned in order rather than each against the starting state.
 *
 * Batches come in the order of their first file, which is the order in which one-by-one opening creates the new instances; moving
 * each batch as a block at its group's end then gives the same tab order as moving the files one at a time.
 */
object RuleSweep {
    /**
     * @param inSplit the split's groups in strip order.
     * @param all every live group in creation order ([inSplit] among them).
     * @param files the split's candidate tabs in their logical order.
     * @param ruleFile what the rules know about a file.
     */
    fun <F> plan(inSplit: List<TabGroup>, all: List<TabGroup>, files: List<F>, ruleFile: (F) -> RuleFile): List<RuleBatch<F>> {
        if (files.isEmpty() || all.none { it.rule?.isActive == true }) return emptyList()
        val own = inSplit.toMutableList()
        val ownIds = own.mapTo(HashSet()) { it.id }
        val batches = LinkedHashMap<String, Pair<TabGroup, MutableList<F>>>()
        for (file in files) {
            val others = all.filter { it.id !in ownIds }
            val hit = RuleMatching.firstMatch(own, others, ruleFile(file)) ?: continue
            if (!hit.inSplit) {
                own += hit.group
                ownIds += hit.group.id
            }
            batches.getOrPut(hit.group.id) { hit.group to ArrayList() }.second += file
        }
        return batches.values.map { (group, list) -> RuleBatch(group, list) }
    }
}
