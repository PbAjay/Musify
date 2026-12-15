package com.ajayrajesh.musify.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ajayrajesh.musify.R
import com.ajayrajesh.musify.ui.theme.MusifyAccent
import com.ajayrajesh.musify.ui.theme.MusifyBackground
import com.ajayrajesh.musify.ui.theme.MusifyCardBorder
import com.ajayrajesh.musify.ui.theme.MusifyMagenta
import com.ajayrajesh.musify.ui.theme.MusifySurface
import com.ajayrajesh.musify.ui.theme.MusifySurfaceElevated
import com.ajayrajesh.musify.ui.theme.MusifyTextMuted
import com.ajayrajesh.musify.ui.theme.MusifyVioletGlow

private enum class AuthMode {
    LOGIN, SIGN_UP, RECOVER_DOB
}

@Composable
fun AuthScreen(
    onLogin: (username: String, password: String) -> String?,
    onSignUp: (username: String, password: String, dob: String, displayName: String) -> String?,
    onRecoverWithDob: (username: String, dob: String, newPassword: String) -> String?
) {
    var mode by remember { mutableStateOf(AuthMode.SIGN_UP) }
    var displayName by remember { mutableStateOf("") }
    var dob by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MusifySurfaceElevated,
        unfocusedContainerColor = MusifySurface,
        focusedBorderColor = MusifyVioletGlow,
        unfocusedBorderColor = MusifyCardBorder,
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        cursorColor = MusifyVioletGlow
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF1A0938), Color(0xFF0B0618), MusifyBackground)
                )
            )
            .statusBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(16.dp))

        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(20.dp))
                .border(1.5.dp, MusifyVioletGlow.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_musify_logo),
                contentDescription = "Musify",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        Spacer(Modifier.height(14.dp))
        Text("Musify", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black)
        Text("By Ajay Rajesh • Personal AI Music", color = MusifyTextMuted, fontSize = 13.sp)

        Spacer(Modifier.height(20.dp))

        if (mode != AuthMode.RECOVER_DOB) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MusifySurface)
                    .border(1.dp, MusifyCardBorder, RoundedCornerShape(14.dp))
                    .padding(4.dp)
            ) {
                listOf(AuthMode.SIGN_UP to "Sign Up", AuthMode.LOGIN to "Log In").forEach { (m, label) ->
                    val selected = mode == m
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (selected) Brush.horizontalGradient(listOf(MusifyAccent, MusifyVioletGlow))
                                else Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                            )
                            .clickable {
                                mode = m
                                errorText = null
                            }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            color = if (selected) Color.White else MusifyTextMuted,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        } else {
            Text(
                text = "Log In / Reset Password with DOB",
                color = MusifyVioletGlow,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(12.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(MusifySurface)
                .border(1.dp, MusifyCardBorder, RoundedCornerShape(20.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (mode == AuthMode.SIGN_UP) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Full Name") },
                    leadingIcon = { Icon(Icons.Rounded.Badge, contentDescription = null, tint = MusifyVioletGlow) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (mode == AuthMode.SIGN_UP) {
                OutlinedTextField(
                    value = dob,
                    onValueChange = { dob = it; errorText = null },
                    label = { Text("Date of Birth (DD/MM/YYYY)") },
                    placeholder = { Text("e.g. 13/11/2009") },
                    leadingIcon = { Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = MusifyVioletGlow) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MusifyAccent.copy(alpha = 0.14f))
                        .border(1.dp, MusifyVioletGlow.copy(alpha = 0.38f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = MusifyVioletGlow, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Remember your Date of Birth — it is required to log in and recover your account if you ever forget your password.",
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            OutlinedTextField(
                value = username,
                onValueChange = { username = it; errorText = null },
                label = { Text("Username") },
                leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null, tint = MusifyVioletGlow) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            if (mode == AuthMode.RECOVER_DOB) {
                OutlinedTextField(
                    value = dob,
                    onValueChange = { dob = it; errorText = null },
                    label = { Text("Date of Birth (DD/MM/YYYY)") },
                    placeholder = { Text("Enter the DOB used at sign up") },
                    leadingIcon = { Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = MusifyVioletGlow) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = password,
                onValueChange = { password = it; errorText = null },
                label = { Text(if (mode == AuthMode.RECOVER_DOB) "New Password" else "Password") },
                leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = MusifyVioletGlow) },
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = MusifyTextMuted
                        )
                    }
                },
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth()
            )

            if (mode == AuthMode.SIGN_UP || mode == AuthMode.RECOVER_DOB) {
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; errorText = null },
                    label = { Text("Confirm Password") },
                    leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null, tint = MusifyVioletGlow) },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (!errorText.isNullOrBlank()) {
                Text(
                    text = errorText!!,
                    color = MusifyMagenta,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Button(
                onClick = {
                    when (mode) {
                        AuthMode.LOGIN -> {
                            errorText = onLogin(username, password)
                        }
                        AuthMode.SIGN_UP -> {
                            if (password != confirmPassword) {
                                errorText = "Passwords do not match"
                            } else {
                                errorText = onSignUp(username, password, dob, displayName)
                            }
                        }
                        AuthMode.RECOVER_DOB -> {
                            if (password != confirmPassword) {
                                errorText = "Passwords do not match"
                            } else {
                                errorText = onRecoverWithDob(username, dob, password)
                            }
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = MusifyAccent, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(50.dp)
            ) {
                Text(
                    text = when (mode) {
                        AuthMode.LOGIN -> "Log In"
                        AuthMode.SIGN_UP -> "Create Account"
                        AuthMode.RECOVER_DOB -> "Reset Password & Log In"
                    },
                    fontWeight = FontWeight.Black,
                    fontSize = 15.sp
                )
            }

            if (mode == AuthMode.LOGIN) {
                TextButton(
                    onClick = {
                        mode = AuthMode.RECOVER_DOB
                        password = ""
                        confirmPassword = ""
                        errorText = null
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Forgot Password? Log in with DOB", color = MusifyVioletGlow, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            } else if (mode == AuthMode.RECOVER_DOB) {
                TextButton(
                    onClick = {
                        mode = AuthMode.LOGIN
                        errorText = null
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text("Back to Log In", color = MusifyTextMuted, fontSize = 13.sp)
                }
            }
        }
    }
}
