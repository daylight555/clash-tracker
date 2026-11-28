package com.example.clashtracker

fun main() {
    val confirmation = PlayConfirmation()
    val knight = "Knight" to 0.93
    val cannon = "Cannon" to 0.92

    check(confirmation.observe(knight, 0) == null)
    check(confirmation.observe(knight, 240) == knight)
    check(confirmation.observe(knight, 480) == null)
    check(confirmation.observe(null, 720) == null)
    check(confirmation.observe(knight, 960) == null)
    check(confirmation.observe(knight, 1200) == null)
    check(confirmation.observe(cannon, 1440) == null)
    check(confirmation.observe(cannon, 1680) == cannon)
    check(confirmation.observe(knight, 1900) == null)
    check(confirmation.observe(knight, 2140) == null)
    check(confirmation.observe(null, 3800) == null)
    check(confirmation.observe(knight, 4040) == null)
    check(confirmation.observe(knight, 4280) == knight)
    confirmation.reset()
    check(confirmation.observe(knight, 4520) == null)
    check(confirmation.observe(knight, 4760) == knight)
    println("Passed transient, duplicate, distinct-play, reappearance and reset checks.")
}
