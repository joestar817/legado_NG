package io.legado.app.ui.book.character

import android.content.Context
import io.legado.app.R
import io.legado.app.data.entities.BookCharacter

object BookCharacterLabels {

    val genderValues = listOf(
        BookCharacter.Gender.UNKNOWN,
        BookCharacter.Gender.MALE,
        BookCharacter.Gender.FEMALE
    )

    fun genderLabel(context: Context, value: String?): String {
        return when (value) {
            BookCharacter.Gender.MALE -> context.getString(R.string.character_gender_male)
            BookCharacter.Gender.FEMALE -> context.getString(R.string.character_gender_female)
            else -> context.getString(R.string.character_gender_unknown)
        }
    }

    fun roleLabel(context: Context, value: String?): String {
        return when (value) {
            BookCharacter.RoleTag.MALE_LEAD -> context.getString(R.string.character_role_male_lead)
            BookCharacter.RoleTag.FEMALE_LEAD -> context.getString(R.string.character_role_female_lead)
            BookCharacter.RoleTag.IMPORTANT_SUPPORT -> context.getString(R.string.character_role_important_support)
            BookCharacter.RoleTag.GENERAL_SUPPORT -> context.getString(R.string.character_role_general_support)
            else -> ""
        }
    }
}
