package com.example.clashtracker

import android.content.Context
import org.json.JSONObject

/** The local catalog uses the English name as the stable key for saved samples. */
object CardDatabase {
    private data class BattleCard(val elixir: Int?, val chineseName: String)

    private lateinit var cards: Map<String, BattleCard>

    @Synchronized
    fun load(context: Context) {
        if (::cards.isInitialized) return
        val json = context.assets.open("elixir_costs.json").bufferedReader().use { it.readText() }
        val rows = JSONObject(json).getJSONArray("cards")
        cards = buildMap {
            for (index in 0 until rows.length()) {
                val card = rows.getJSONObject(index)
                if (card.getString("type") == "tower_troop") continue
                val elixir = if (card.isNull("elixir")) null else card.getInt("elixir")
                put(card.getString("name"), BattleCard(elixir, card.optString("name_zh")))
            }
        }
    }

    /** Variable-cost cards need more evidence before they can affect elixir. */
    fun costOf(cardName: String): Int? = cards[cardName]?.elixir

    fun allCardNames(): Set<String> = cards.keys

    fun displayName(cardName: String): String {
        val chineseName = cards[cardName]?.chineseName.orEmpty()
        return if (chineseName.isBlank()) cardName else "$cardName · $chineseName"
    }
}
