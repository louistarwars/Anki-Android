// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.learning.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import anki.scheduler.CardAnswer.Rating
import com.ichi2.anki.CommonString
import com.ichi2.anki.common.android.R as CommonR

/**
 * Again / Hard / Good / Easy, in the colors of the study screen.
 * @param intervals the interval of each button, for example `10m`. Empty: no intervals
 */
@Composable
fun GradeButtons(
    onGrade: (Rating) -> Unit,
    modifier: Modifier = Modifier,
    intervals: List<String> = emptyList(),
    enabled: Boolean = true,
) {
    val buttons =
        listOf(
            Triple(Rating.AGAIN, CommonString.ease_button_again, colorResource(CommonR.color.material_red_700)),
            Triple(Rating.HARD, CommonString.ease_button_hard, colorResource(CommonR.color.material_blue_grey_700)),
            Triple(Rating.GOOD, CommonString.ease_button_good, colorResource(CommonR.color.material_green_500)),
            Triple(Rating.EASY, CommonString.ease_button_easy, colorResource(CommonR.color.material_light_blue_500)),
        )
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        buttons.forEachIndexed { index, (rating, label, color) ->
            Button(
                onClick = { onGrade(rating) },
                enabled = enabled,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
                contentPadding =
                    androidx.compose.foundation.layout
                        .PaddingValues(horizontal = 2.dp, vertical = 6.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    intervals.getOrNull(index)?.let { Text(it, fontSize = 11.sp) }
                    Text(stringResource(label), fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}
