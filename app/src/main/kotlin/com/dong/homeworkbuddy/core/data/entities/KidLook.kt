package com.dong.homeworkbuddy.core.data.entities

import kotlinx.serialization.Serializable

/**
 * The child's friend: one of the 12 Vietnamese zodiac animals (server/CONTRACT.md §20).
 * - The order is the zodiac order. The picker shows them in this order.
 * - The Vietnamese zodiac has the cat (Mão), not the rabbit.
 * - Saved by name in Room and sent by name to the server. Never rename an entry.
 */
@Serializable
enum class KidAnimal(val label: String) {
    RAT("Chuột"),
    OX("Trâu"),
    TIGER("Hổ"),
    CAT("Mèo"),
    DRAGON("Rồng"),
    SNAKE("Rắn"),
    HORSE("Ngựa"),
    GOAT("Dê"),
    MONKEY("Khỉ"),
    ROOSTER("Gà"),
    DOG("Chó"),
    PIG("Lợn"),
}

/** The child's color (server/CONTRACT.md §20). Saved and sent by name. Never rename an entry. */
@Serializable
enum class KidColor {
    BLUE,
    GREEN,
    ORANGE,
    PINK,
    PURPLE,
    YELLOW,
}

/** The child's friend and color. Both are set together, or the child has no look yet (null). */
data class KidLook(val animal: KidAnimal, val color: KidColor)

/** Null unless both parts are set. Why: the server always writes both, so one alone is never valid. */
fun kidLookOf(animal: KidAnimal?, color: KidColor?): KidLook? =
    if (animal != null && color != null) KidLook(animal, color) else null
