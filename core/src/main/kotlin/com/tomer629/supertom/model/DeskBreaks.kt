package com.tomer629.supertom.model

enum class Gear(val label: String, val tag: String) {
    NONE("None", "bodyweight"), BAND("Band", "bands"), DB("Dumbbells", "fixed_dumbbells")
}

enum class Intensity(val label: String) { LIGHT("Light"), MEDIUM("Medium"), HIGH("High") }

data class Movement(val name: String, val muscle: String, val reps: Int, val cue: String, val gear: Gear = Gear.NONE)

data class Routine(val title: String, val minutes: Int, val intensity: Intensity, val moves: List<Movement>) {
    val muscles = moves.map { it.muscle }.distinct()
    val gear = moves.firstOrNull { it.gear != Gear.NONE }?.gear ?: Gear.NONE

    fun matches(time: Int?, effort: Intensity?, equipment: Gear?, muscle: String?) =
        (time == null || minutes == time) && (effort == null || effort == intensity) &&
            (equipment == null || gear == equipment) && (muscle == null || muscle in muscles)

    fun preference(tier: Tier, planned: Set<String>, recent: Set<String>): Int {
        val desired = when (tier) {
            Tier.RED -> Intensity.LIGHT
            Tier.YELLOW -> Intensity.MEDIUM
            Tier.GREEN -> Intensity.HIGH
        }
        return (if (intensity == desired) 8 else 0) -
            muscles.count { it in recent } * 3 - muscles.count { it in planned } * 2
    }
}

object DeskBreaks {
    private val tuck = Movement("Chin Tuck", "Neck", 8, "Look ahead. Draw your chin straight back gently, hold for two seconds and release.")
    private val squeeze = Movement("Shoulder Blade Squeeze", "Back", 12, "Sit tall with arms relaxed. Draw shoulder blades together, hold briefly and release.")
    private val wall = Movement("Wall Slide", "Shoulders", 10, "Face a wall with forearms against it. Slide up within a comfortable range, then lower.")
    private val pull = Movement("Band Pullapart", "Back", 20, "Hold a band at chest height. Spread your hands apart with soft elbows, then return slowly.", Gear.BAND)
    private val raise = Movement("Banded Lateral Raise", "Shoulders", 12, "Stand on the band, holding one end in each hand. Lift arms out to shoulder height, then lower.", Gear.BAND)
    private val curl = Movement("Cross Body Hammer Curl", "Biceps", 12, "Palms in, curl one weight toward the opposite shoulder. Alternate arms. Log reps per arm.", Gear.DB)
    private val press = Movement("Arnold Press (Dumbbell)", "Shoulders", 10, "Start at shoulder height, palms in. Rotate palms forward as you press up. Reverse slowly.", Gear.DB)
    private val row = Movement("Tripod Row", "Back", 10, "Brace one hand on a stable surface. Pull the weight toward your hip. Repeat on both sides. Log reps per arm.", Gear.DB)
    private val squat = Movement("Bodyweight Squat", "Quads", 12, "Feet shoulder width apart, sit hips back and bend your knees. Push through your feet to stand.")
    private val calf = Movement("Standing Calf Raise", "Calves", 15, "Hold a stable support. Rise onto your toes, pause, then lower your heels slowly.")
    private val march = Movement("Standing Knee Drive", "Core", 20, "Stand tall and bring alternating knees toward your chest. Count each lift.")
    private val lunge = Movement("Reverse Lunge", "Quads", 12, "Step back, bend both knees and push through the front foot to return. Alternate legs. Count total reps.")
    private val hinge = Movement("Standing Hip Hinge", "Hamstrings", 12, "Soften your knees and push hips back with a flat back. Squeeze your glutes to stand.")
    private val push = Movement("Wall Push Up", "Chest", 15, "Place hands against a wall at shoulder height. Bend elbows to approach the wall, then press away.")
    private val jack = Movement("Step Jack", "Cardio", 30, "Step out to one side while raising arms, then step back. Alternate sides. Count each step out.")
    private val twist = Movement("Seated Trunk Turn", "Core", 10, "Sit tall, feet planted. Turn gently to each side and return to center. Count both sides together.")
    private val pullUp = Movement("Pull Up", "Back", 10, "Start from a full hang, drive elbows down until chin clears the bar, and lower under control.")

    val all = listOf(
        Routine("Posture Reset", 2, Intensity.LIGHT, listOf(tuck, squeeze)),
        Routine("Leg Wake-Up", 3, Intensity.MEDIUM, listOf(squat, calf, march)),
        Routine("Band Shoulders", 3, Intensity.LIGHT, listOf(wall, pull, raise)),
        Routine("Arm Pump", 5, Intensity.MEDIUM, listOf(curl, press, row)),
        Routine("Full Body Blast", 5, Intensity.HIGH, listOf(jack, squat, push, lunge, march)),
        Routine("Seated Reset", 2, Intensity.LIGHT, listOf(twist, squeeze)),
        Routine("Band Express", 1, Intensity.LIGHT, listOf(pull)),
        Routine("Quick Cardio", 2, Intensity.HIGH, listOf(jack, march)),
        Routine("Pull-Up Sets", 2, Intensity.HIGH, listOf(pullUp)),
        Routine("Hips and Calves", 3, Intensity.LIGHT, listOf(hinge, calf, squat)),
        Routine("Push and Pull", 3, Intensity.MEDIUM, listOf(push, pull, raise)),
        Routine("Dumbbell Pair", 2, Intensity.MEDIUM, listOf(curl, press)),
        Routine("Core and Legs", 5, Intensity.MEDIUM, listOf(twist, hinge, squat, march, calf))
    )
    val moves = all.flatMap { it.moves }.associateBy { it.name }
}
