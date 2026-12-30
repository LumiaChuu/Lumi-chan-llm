package dev.lumia.lumichan

import androidx.annotation.DrawableRes
import dev.lumia.lumichan.avatar.LumiAvatarExpression

/** Face tiles cut from Lumi's character design sheet, one per semantic avatar expression. */
@DrawableRes
internal fun faceResFor(expression: LumiAvatarExpression): Int = when (expression) {
    LumiAvatarExpression.NEUTRAL -> R.drawable.lumi_face_neutral
    LumiAvatarExpression.HAPPY -> R.drawable.lumi_face_happy
    LumiAvatarExpression.EXCITED -> R.drawable.lumi_face_excited
    LumiAvatarExpression.SHY -> R.drawable.lumi_face_shy
    LumiAvatarExpression.LAUGHING -> R.drawable.lumi_face_laughing
    LumiAvatarExpression.SAD -> R.drawable.lumi_face_sad
    LumiAvatarExpression.THINKING -> R.drawable.lumi_face_thinking
    LumiAvatarExpression.CONFUSED -> R.drawable.lumi_face_confused
    LumiAvatarExpression.SURPRISED -> R.drawable.lumi_face_surprised
    LumiAvatarExpression.ANGRY -> R.drawable.lumi_face_angry
    LumiAvatarExpression.SLEEPY -> R.drawable.lumi_face_sleepy
    LumiAvatarExpression.WINK -> R.drawable.lumi_face_wink
    LumiAvatarExpression.POUTY -> R.drawable.lumi_face_pouty
    LumiAvatarExpression.CRYING -> R.drawable.lumi_face_crying
}
