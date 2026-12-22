package com.example.burracoonline.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.burracoonline.shared.model.Card
import com.example.burracoonline.ui.theme.CardBackBlue
import com.example.burracoonline.ui.theme.CardBackPattern
import com.example.burracoonline.ui.theme.GoldAccent
import com.example.burracoonline.ui.theme.IvoryCard
import com.example.burracoonline.ui.theme.PinellaTeal
import com.example.burracoonline.ui.theme.SuitBlack
import com.example.burracoonline.ui.theme.SuitRed
import com.example.burracoonline.ui.theme.WildcardPurple

@Composable
fun PlayingCardView(
    card: Card,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    compact: Boolean = false,
    width: Dp = if (compact) 42.dp else 62.dp,
    height: Dp = if (compact) 60.dp else 90.dp,
    onClick: (() -> Unit)? = null
) {
    val lift by animateDpAsState(targetValue = if (selected) (-12).dp else 0.dp, label = "cardLift")
    val inkColor = when {
        card.isJoker -> WildcardPurple
        card.suit?.isRed == true -> SuitRed
        else -> SuitBlack
    }
    val borderColor = when {
        selected -> GoldAccent
        card.isJoker -> WildcardPurple.copy(alpha = 0.7f)
        card.isPinella -> PinellaTeal.copy(alpha = 0.7f)
        else -> Color(0xFFD5CFC0)
    }
    val borderWidth = if (selected) 2.5.dp else 1.dp

    Surface(
        modifier = modifier
            .offset(y = lift)
            .width(width)
            .height(height)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        shape = RoundedCornerShape(if (compact) 6.dp else 9.dp),
        color = IvoryCard,
        shadowElevation = if (selected) 10.dp else 3.dp,
        border = BorderStroke(borderWidth, borderColor)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (compact) 3.dp else 5.dp, vertical = if (compact) 2.dp else 4.dp)
        ) {
            if (card.isJoker) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "★",
                        color = WildcardPurple,
                        fontSize = if (compact) 16.sp else 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (!compact) {
                        Text(
                            text = "JOLLY",
                            color = WildcardPurple,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.align(Alignment.TopStart),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy((-3).dp)
                ) {
                    Text(
                        text = card.rank.symbol,
                        color = inkColor,
                        fontSize = if (compact) 12.sp else 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = card.suit?.symbol.orEmpty(),
                        color = inkColor,
                        fontSize = if (compact) 10.sp else 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (!compact) {
                    Text(
                        text = card.suit?.symbol.orEmpty(),
                        color = inkColor.copy(alpha = 0.85f),
                        fontSize = 24.sp,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                if (card.isPinella) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .clip(RoundedCornerShape(3.dp))
                            .background(PinellaTeal)
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = if (compact) "P" else "PIN",
                            color = Color.White,
                            fontSize = if (compact) 7.sp else 8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else if (!compact) {
                    Text(
                        text = card.rank.symbol,
                        color = inkColor.copy(alpha = 0.6f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.BottomEnd)
                    )
                }
            }
        }
    }
}

@Composable
fun CardBackView(
    count: Int,
    label: String? = null,
    modifier: Modifier = Modifier,
    width: Dp = 56.dp,
    height: Dp = 80.dp,
    highlightBorder: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier
            .width(width)
            .height(height)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        shape = RoundedCornerShape(8.dp),
        color = CardBackBlue,
        shadowElevation = 4.dp,
        border = BorderStroke(
            width = if (highlightBorder) 2.dp else 1.5.dp,
            color = if (highlightBorder) GoldAccent else IvoryCard.copy(alpha = 0.85f)
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(CardBackPattern)
                .border(1.dp, GoldAccent.copy(alpha = 0.45f), RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "$count",
                    color = IvoryCard,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                if (label != null) {
                    Text(
                        text = label,
                        color = GoldAccent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
