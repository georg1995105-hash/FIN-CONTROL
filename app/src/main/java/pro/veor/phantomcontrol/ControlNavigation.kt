package pro.veor.phantomcontrol

/** Four persistent tab stacks. Background data never owns navigation. */
internal data class ControlNavigation(
    val tab: Int = 0,
    val stacks: List<List<Int>> = roots.map { listOf(it) },
    val previousTabs: List<Int> = emptyList(),
) {
    val page: Int get() = stacks[tab].last()
    val canGoBack: Boolean get() = stacks[tab].size > 1 || previousTabs.isNotEmpty()
    fun select(destination: Int): ControlNavigation {
        require(destination in 0..14)
        val root = roots.indexOf(destination)
        if (root >= 0) {
            if (root == tab) return copy(stacks=stacks.mapIndexed { i, stack ->
                if(i==tab) listOf(destination) else stack
            })
            return copy(tab = root, previousTabs = (previousTabs + tab).takeLast(16))
        }
        val owner=if(destination==14)tab else ownerTab(destination)
        if(owner!=tab)return select(roots[owner]).select(destination)
        if (page == destination) return this
        return copy(stacks = stacks.mapIndexed { i, stack ->
            if (i == tab) stack.take(15) + destination else stack
        })
    }
    fun back(): ControlNavigation = when {
        stacks[tab].size > 1 -> copy(stacks = stacks.mapIndexed { i, stack ->
            if (i == tab) stack.dropLast(1) else stack
        })
        previousTabs.isNotEmpty() -> copy(tab = previousTabs.last(), previousTabs = previousTabs.dropLast(1))
        else -> this
    }
    /** Pairing keeps its open Settings page; a restored/different journal owns its saved stacks. */
    fun bindJournal(previous: String?, next: String?, saved: String, locked: Boolean = false): ControlNavigation = when {
        locked -> ControlNavigation()
        previous == next -> this
        next == null -> if(page==3)ControlNavigation().select(3) else ControlNavigation()
        previous == null && saved.isEmpty() -> this
        else -> restore(saved)
    }
    fun encode(): String = (listOf(tab.toString(), previousTabs.joinToString(",")) +
        stacks.map { it.joinToString(",") }).joinToString("|")
    companion object {
        val roots = listOf(0, 2, 8, 6)
        private fun ownerTab(destination:Int)=when(destination) {
            0,14->0
            2,13->1
            8->2
            else->3
        }
        fun restore(value: String): ControlNavigation = runCatching {
            require(value.length <= 512)
            val parts = value.split('|')
            require(parts.size == 6)
            fun numbers(text: String) = if (text.isEmpty()) emptyList() else text.split(',').map(String::toInt)
            val tab = parts[0].toInt()
            val previous = numbers(parts[1])
            val stacks = parts.drop(2).map(::numbers)
            require(tab in 0..3 && previous.size <= 16 && previous.all { it in 0..3 })
            stacks.forEachIndexed { i, stack ->
                require(stack.size in 1..16 && stack.first() == roots[i] &&
                    stack.drop(1).all { it in 0..14 && it !in roots })
            }
            // Early source candidates allowed Settings in Home's stack.
            // Retain valid stacks and move the visible legacy child to its owner.
            val visible=stacks[tab].last()
            val owned=stacks.mapIndexed { i,stack -> stack.filter{it==14 || ownerTab(it)==i} }
            val owner=if(visible==14)tab else ownerTab(visible)
            val normalized=ControlNavigation(owner,owned,previous)
            if(visible in roots || normalized.page==visible)normalized else normalized.select(visible)
        }.getOrDefault(ControlNavigation())
    }
}
