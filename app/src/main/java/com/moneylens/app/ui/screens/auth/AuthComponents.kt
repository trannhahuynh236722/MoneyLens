package com.moneylens.app.ui.screens.auth

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.R
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun AuthBrandHeader(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val palette = AuthV2Theme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 10.dp)
    ) {
        Image(
            painter = painterResource(R.drawable.auth_moneylens_logo),
            contentDescription = null,
            modifier = Modifier
                .size(if (compact) 30.dp else 40.dp)
                .clip(RoundedCornerShape(if (compact) 9.dp else 12.dp))
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Money",
                color = palette.inkPrimary,
                fontSize = if (compact) 17.sp else 22.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "Lens",
                color = palette.accentPrimary,
                fontSize = if (compact) 17.sp else 22.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

@Composable
fun AuthBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = AuthV2Theme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 450f),
        label = "auth_back_scale"
    )

    Surface(
        onClick = onBack,
        interactionSource = interactionSource,
        modifier = modifier
            .size(44.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .semantics { contentDescription = "Quay lại" },
        shape = CircleShape,
        color = palette.cardSurface.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, palette.cardBorder),
        shadowElevation = 2.dp
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = null,
                tint = palette.inkPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
fun AuthMascotStage(
    modifier: Modifier = Modifier,
    size: Dp = 156.dp,
    @DrawableRes badgeRes: Int? = null,
    privacyShy: Boolean = false,
    celebrating: Boolean = false
) {
    val palette = AuthV2Theme.colors
    val stageSize = (size * 0.56f).coerceIn(72.dp, 108.dp)
    val effectiveBadgeRes = when {
        badgeRes != null -> badgeRes
        privacyShy -> R.drawable.auth_badge_reset
        else -> null
    }

    Box(
        modifier = modifier.size(stageSize),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = palette.cardSurface.copy(alpha = if (palette.isDark) 0.28f else 0.55f),
                radius = this.size.minDimension * 0.48f
            )
            drawCircle(
                color = palette.goldAccent.copy(alpha = if (celebrating) 0.24f else 0.12f),
                radius = this.size.minDimension * 0.36f
            )
        }

        Image(
            painter = painterResource(R.drawable.auth_moneylens_logo),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(stageSize * 0.68f)
        )

        AnimatedContent(
            targetState = effectiveBadgeRes,
            transitionSpec = {
                (fadeIn(tween(220)) + scaleIn(initialScale = 0.72f)) togetherWith
                    (fadeOut(tween(150)) + scaleOut(targetScale = 0.72f))
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 2.dp, bottom = 2.dp),
            label = "auth_stage_badge"
        ) { targetBadge ->
            if (targetBadge != null) {
                Surface(
                    shape = CircleShape,
                    color = palette.cardSurface,
                    shadowElevation = 4.dp,
                    border = BorderStroke(1.5.dp, palette.cardBorder),
                    modifier = Modifier.size((stageSize * 0.36f).coerceIn(30.dp, 42.dp))
                ) {
                    Image(
                        painter = painterResource(targetBadge),
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(3.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun AuthCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = AuthV2Theme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(30.dp),
        color = palette.cardSurface,
        border = BorderStroke(1.dp, palette.cardBorder),
        shadowElevation = if (palette.isDark) 6.dp else 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            content = content
        )
    }
}

enum class AuthInputIcon {
    PERSON,
    EMAIL,
    LOCK
}

@Composable
fun AuthInputField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    leadingIcon: AuthInputIcon? = null,
    secure: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    onFocusChanged: (Boolean) -> Unit = {},
    onVisibilityChanged: (Boolean) -> Unit = {}
) {
    val palette = AuthV2Theme.colors
    var visible by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }

    val borderColor by animateColorAsState(
        targetValue = if (focused) palette.fieldFocusedBorder else palette.fieldBorder,
        animationSpec = tween(200),
        label = "auth_field_border"
    )
    val containerColor by animateColorAsState(
        targetValue = if (focused) palette.cardSurface else palette.fieldSurface,
        animationSpec = tween(200),
        label = "auth_field_container"
    )

    val vectorIcon: ImageVector? = when (leadingIcon) {
        AuthInputIcon.PERSON -> Icons.Outlined.Person
        AuthInputIcon.EMAIL -> Icons.Outlined.Email
        AuthInputIcon.LOCK -> Icons.Outlined.Lock
        null -> null
    }

    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { state ->
                if (focused != state.isFocused) {
                    focused = state.isFocused
                    onFocusChanged(state.isFocused)
                }
            },
        singleLine = true,
        placeholder = {
            Text(
                text = label,
                fontSize = 14.sp,
                color = palette.inkMuted
            )
        },
        shape = RoundedCornerShape(18.dp),
        leadingIcon = vectorIcon?.let { icon ->
            {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (focused) palette.accentPrimary else palette.inputIconMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        },
        trailingIcon = if (secure) {
            {
                IconButton(
                    onClick = {
                        visible = !visible
                        onVisibilityChanged(visible)
                    }
                ) {
                    AnimatedContent(
                        targetState = visible,
                        transitionSpec = {
                            (fadeIn(tween(150)) + scaleIn(initialScale = 0.8f)) togetherWith
                                (fadeOut(tween(120)) + scaleOut(targetScale = 0.8f))
                        },
                        label = "auth_password_eye"
                    ) { isVisible ->
                        Icon(
                            imageVector = if (isVisible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = if (isVisible) "Ẩn mật khẩu" else "Hiện mật khẩu",
                            tint = if (isVisible) palette.accentPrimary else palette.inputIconMuted
                        )
                    }
                }
            }
        } else null,
        visualTransformation = if (secure && !visible) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (secure) KeyboardType.Password else keyboardType,
            imeAction = imeAction
        ),
        keyboardActions = KeyboardActions(
            onNext = { onImeAction() },
            onDone = { onImeAction() }
        ),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = palette.inkPrimary,
            unfocusedTextColor = palette.inkPrimary,
            cursorColor = palette.accentPrimary,
            focusedContainerColor = containerColor,
            unfocusedContainerColor = containerColor,
            focusedBorderColor = borderColor,
            unfocusedBorderColor = borderColor
        )
    )
}

@Composable
fun AuthCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier
) {
    val palette = AuthV2Theme.colors
    val boxBg by animateColorAsState(
        targetValue = if (checked) palette.primaryButton else palette.fieldSurface,
        animationSpec = tween(180),
        label = "auth_checkbox_bg"
    )
    val boxBorder by animateColorAsState(
        targetValue = if (checked) palette.primaryButton else palette.fieldBorder,
        animationSpec = tween(180),
        label = "auth_checkbox_border"
    )
    val checkScale by animateFloatAsState(
        targetValue = if (checked) 1f else 0.7f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 500f),
        label = "auth_checkbox_scale"
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                role = Role.Checkbox,
                onValueChange = onCheckedChange
            )
            .semantics { contentDescription = label }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(boxBg)
                .border(1.5.dp, boxBorder, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = checked,
                enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.6f),
                exit = fadeOut(tween(100)) + scaleOut(targetScale = 0.6f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = palette.onPrimaryButton,
                    modifier = Modifier
                        .size(14.dp)
                        .graphicsLayer {
                            scaleX = checkScale
                            scaleY = checkScale
                        }
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = palette.inkSecondary,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun AuthPrimaryButton(
    label: String,
    busy: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val palette = AuthV2Theme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !busy) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f),
        label = "auth_primary_btn_scale"
    )

    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = RoundedCornerShape(27.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.primaryButton,
            contentColor = palette.onPrimaryButton,
            disabledContainerColor = palette.disabledPrimaryButton,
            disabledContentColor = palette.onDisabledPrimaryButton
        ),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 3.dp,
            pressedElevation = 1.dp,
            disabledElevation = 0.dp
        )
    ) {
        AnimatedContent(
            targetState = busy,
            transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
            label = "auth_primary_btn_content"
        ) { isBusy ->
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.4.dp,
                    color = palette.onPrimaryButton
                )
            } else {
                Text(
                    text = label,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        }
    }
}

@Composable
fun AuthSecondaryButton(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val palette = AuthV2Theme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.965f else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 420f),
        label = "auth_secondary_btn_scale"
    )

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = RoundedCornerShape(26.dp),
        border = BorderStroke(1.dp, palette.secondaryButtonBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = palette.secondaryButton,
            contentColor = palette.onSecondaryButton
        )
    ) {
        Text(
            text = label,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp
        )
    }
}

@Composable
fun AuthSocialButtons(
    model: AuthViewModel,
    modifier: Modifier = Modifier,
    registration: Boolean = false
) {
    val context = LocalContext.current
    val palette = AuthV2Theme.colors

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AuthSocialPill(
            provider = "Google",
            badgeText = "G",
            badgeBg = Color(0xFFFFE4E9),
            badgeFg = Color(0xFFD94C64),
            label = if (registration) "G Google" else "Google",
            enabled = !model.busy,
            modifier = Modifier.weight(1f),
            palette = palette
        ) {
            model.social("Google", context)
        }
        AuthSocialPill(
            provider = "Facebook",
            badgeText = "f",
            badgeBg = Color(0xFFE7EEFF),
            badgeFg = Color(0xFF3E6AE1),
            label = if (registration) "f Facebook" else "Facebook",
            enabled = !model.busy,
            modifier = Modifier.weight(1f),
            palette = palette
        ) {
            model.social("Facebook", context)
        }
    }
}

@Composable
private fun AuthSocialPill(
    provider: String,
    badgeText: String,
    badgeBg: Color,
    badgeFg: Color,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    palette: AuthV2Palette,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 420f),
        label = "social_pill_$provider"
    )

    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .height(50.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = RoundedCornerShape(25.dp),
        border = BorderStroke(1.dp, palette.socialBorder),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = palette.socialSurface,
            contentColor = palette.inkPrimary
        ),
        contentPadding = PaddingValues(horizontal = 12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = badgeText,
                color = badgeFg,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (label.startsWith("G ") || label.startsWith("f ")) provider else label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun AuthOtpBoxes(
    otp: String,
    onOtpChange: (String) -> Unit,
    enabled: Boolean,
    isError: Boolean,
    shakeTrigger: Int,
    modifier: Modifier = Modifier
) {
    val palette = AuthV2Theme.colors
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val shakeOffset = remember { Animatable(0f) }

    LaunchedEffect(shakeTrigger) {
        if (shakeTrigger > 0) {
            val offsets = listOf(-12f, 12f, -9f, 9f, -5f, 5f, 0f)
            offsets.forEach { target ->
                shakeOffset.animateTo(target, animationSpec = tween(durationMillis = 48))
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .offset { IntOffset(shakeOffset.value.dp.roundToPx(), 0) }
            .clickable(enabled = enabled) {
                focusRequester.requestFocus()
                keyboardController?.show()
            },
        contentAlignment = Alignment.Center
    ) {
        BasicTextField(
            value = otp,
            onValueChange = { input ->
                val digits = input.filter { it.isDigit() }.take(6)
                onOtpChange(digits)
            },
            enabled = enabled,
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            modifier = Modifier
                .focusRequester(focusRequester)
                .size(1.dp)
                .semantics { contentDescription = "Nhập mã OTP 6 chữ số" }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until 6) {
                val char = otp.getOrNull(i)?.toString().orEmpty()
                val isFocused = enabled && (otp.length == i || (i == 5 && otp.length == 6))
                val borderColor by animateColorAsState(
                    targetValue = when {
                        isError -> palette.errorInk
                        isFocused -> palette.fieldFocusedBorder
                        char.isNotEmpty() -> palette.accentSecondary
                        else -> palette.fieldBorder
                    },
                    animationSpec = tween(180),
                    label = "otp_border_$i"
                )
                val borderWidth by animateDpAsState(
                    targetValue = if (isFocused || isError) 2.dp else 1.dp,
                    animationSpec = tween(180),
                    label = "otp_width_$i"
                )
                val bgColor by animateColorAsState(
                    targetValue = when {
                        isError -> palette.errorSurface
                        char.isNotEmpty() -> palette.cardSubSurface
                        else -> palette.fieldSurface
                    },
                    animationSpec = tween(180),
                    label = "otp_bg_$i"
                )

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(bgColor)
                        .border(borderWidth, borderColor, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = char,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = if (isError) palette.errorInk else palette.inkPrimary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
fun AuthMessage(model: AuthViewModel) {
    val palette = AuthV2Theme.colors
    model.message?.let { text ->
        AlertDialog(
            onDismissRequest = model::dismissMessage,
            containerColor = palette.cardSurface,
            titleContentColor = palette.inkPrimary,
            textContentColor = palette.inkSecondary,
            shape = RoundedCornerShape(26.dp),
            title = {
                Text(
                    text = "MoneyLens",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = text,
                    lineHeight = 21.sp
                )
            },
            confirmButton = {
                TextButton(onClick = model::dismissMessage) {
                    Text(
                        text = "Đã hiểu",
                        color = palette.accentPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        )
    }
}

@Composable
fun AuthConfettiOverlay(modifier: Modifier = Modifier) {
    val palette = AuthV2Theme.colors
    val infinite = rememberInfiniteTransition(label = "auth_confetti")
    val progress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "auth_confetti_progress"
    )

    val particles = remember(palette.isDark) {
        listOf(
            Triple(0.12f, 0.14f, Color(0xFF829BB5)),
            Triple(0.24f, 0.08f, Color(0xFFD9AD91)),
            Triple(0.38f, 0.18f, Color(0xFFB5C2AE)),
            Triple(0.54f, 0.10f, Color(0xFFA3BCD6)),
            Triple(0.72f, 0.16f, Color(0xFFE0BA9E)),
            Triple(0.86f, 0.11f, Color(0xFF829BB5)),
            Triple(0.18f, 0.30f, Color(0xFFB5C2AE)),
            Triple(0.82f, 0.28f, Color(0xFFD9AD91)),
            Triple(0.08f, 0.42f, Color(0xFFA3BCD6)),
            Triple(0.91f, 0.40f, Color(0xFFB5C2AE))
        )
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        particles.forEachIndexed { idx, (xRatio, baseY, color) ->
            val yOffset = ((baseY + progress * (0.25f + (idx % 3) * 0.08f)) % 0.6f) * size.height
            val sway = sin((progress * 2f * PI + idx).toDouble()).toFloat() * 14f
            val cx = size.width * xRatio + sway
            val angle = (progress * 360f + idx * 38f) % 360f
            rotate(degrees = angle, pivot = Offset(cx, yOffset)) {
                if (idx % 2 == 0) {
                    drawRect(
                        color = color.copy(alpha = 0.75f),
                        topLeft = Offset(cx - 5.dp.toPx(), yOffset - 3.dp.toPx()),
                        size = Size(10.dp.toPx(), 6.dp.toPx())
                    )
                } else {
                    drawCircle(
                        color = color.copy(alpha = 0.78f),
                        radius = 4.dp.toPx(),
                        center = Offset(cx, yOffset)
                    )
                }
            }
        }
    }
}
