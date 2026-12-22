package com.example.burracoonline.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.burracoonline.shared.model.BurracoType
import com.example.burracoonline.shared.model.Meld
import com.example.burracoonline.ui.theme.BurracoCleanBg
import com.example.burracoonline.ui.theme.BurracoDirtyBg
import com.example.burracoonline.ui.theme.BurracoSemiBg
import com.example.burracoonline.ui.theme.FeltDark
import com.example.burracoonline.ui.theme.GoldAccent

@Composable
fun MeldRow(
    meld: Meld,
    canAttach: Boolean,
    modifier: Modifier = Modifier,
    onAttachClick: (() -> Unit)? = null
) {
    val overlapStep = 24.dp
    val cardWidth = 42.dp
    val totalWidth = cardWidth + overlapStep * (meld.cards.size - 1).coerceAtLeast(0)

    Surface(
        modifier = modifier.then(
            if (canAttach && onAttachClick != null) Modifier.clickable { onAttachClick() } else Modifier
        ),
        shape = RoundedCornerShape(10.dp),
        color = FeltDark.copy(alpha = 0.45f),
        border = if (canAttach) BorderStroke(1.5.dp, GoldAccent) else null
    ) {
        Column(modifier = Modifier.padding(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 3.dp)
            ) {
                if (meld.burracoType != BurracoType.NONE) {
                    val badgeColor = when (meld.burracoType) {
                        BurracoType.CLEAN -> BurracoCleanBg
                        BurracoType.SEMI_CLEAN -> BurracoSemiBg
                        BurracoType.DIRTY -> BurracoDirtyBg
                        BurracoType.NONE -> Color.Transparent
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(badgeColor)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "${meld.burracoType.italianLabel} +${meld.burracoType.bonusPoints}",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                }
                if (canAttach) {
                    Text(
                        text = "+ Attacca",
                        color = GoldAccent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Box(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .width(totalWidth)
                    .height(60.dp)
            ) {
                meld.cards.forEachIndexed { idx, card ->
                    PlayingCardView(
                        card = card,
                        compact = true,
                        modifier = Modifier.offset(x = overlapStep * idx)
                    )
                }
            }
        }
    }
}
