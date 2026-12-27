package com.n1.codecbench

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.n1.codecbench.ui.ConfigScreen
import com.n1.codecbench.ui.HistoryScreen
import com.n1.codecbench.ui.ReportScreen
import com.n1.codecbench.ui.RunScreen
import com.n1.codecbench.ui.VideosScreen
import com.n1.codecbench.ui.theme.CodecBenchTheme
import com.n1.codecbench.util.LanguageManager

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LanguageManager.init(applicationContext)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            runCatching { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001) }
        }
        setContent {
            CodecBenchTheme {
                CodecBenchApp()
            }
        }
    }
}

@Composable
private fun CodecBenchApp() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "config") {
        composable("config") {
            ConfigScreen(
                onStart = { nav.navigate("run") },
                onHistory = { nav.navigate("history") },
                onVideos = { nav.navigate("videos") }
            )
        }
        composable("run") {
            RunScreen(
                onDone = { id ->
                    nav.navigate("report/$id") {
                        popUpTo("config")
                    }
                },
                onBack = { nav.popBackStack() }
            )
        }
        composable(
            route = "report/{id}",
            arguments = listOf(navArgument("id") { type = NavType.StringType })
        ) { entry ->
            val id = entry.arguments?.getString("id").orEmpty()
            ReportScreen(reportId = id, onBack = { nav.popBackStack() })
        }
        composable("history") {
            HistoryScreen(
                onOpen = { id -> nav.navigate("report/$id") },
                onBack = { nav.popBackStack() }
            )
        }
        composable("videos") {
            VideosScreen(onBack = { nav.popBackStack() })
        }
    }
}
