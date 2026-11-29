package dk.bjarkebjarke.tally

/**
 * The icon 04-4 "Overhang" shape (owner decisions 7242783951 and 7243432828 item 1) in the canvas's viewBox 100: the
 * roof line over a list card with a check and two rows. ic_launcher_foreground.xml draws the same path data
 * (OverhangShapeTest), scaled into the adaptive icon's safe zone.
 */
object OverhangShape {
    const val ROOF = "M19,45L50,20L81,45"
    const val CARD = "M32,45h36a5,5 0 0 1 5,5v23a5,5 0 0 1 -5,5h-36a5,5 0 0 1 -5,-5v-23a5,5 0 0 1 5,-5z"
    const val CHECK = "M33,56L37.5,60.5L45,52"
    const val ROWS = "M51,57H66M34,69H66"
    const val ROOF_WIDTH = 7f
    const val LINE_WIDTH = 5f
    const val VIEW_BOX = 100f
}
