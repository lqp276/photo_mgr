package com.husky.album

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import coil.compose.LocalImageLoader
import com.husky.album.ui.AppRoot
import com.husky.album.ui.theme.MyAlbumTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        Log.i(Diag.TAG, "onCreate")
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyAlbumTheme {
                // Share the session-cookie-carrying OkHttp client with Coil so
                // thumbnail requests are authenticated like API calls.
                CompositionLocalProvider(LocalImageLoader provides Images.loader) {
                    AppRoot()
                }
            }
        }
    }

    override fun onStart() {
        Log.i(Diag.TAG, "onStart")
        super.onStart()
    }

    override fun onResume() {
        Log.i(Diag.TAG, "onResume")
        super.onResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        Log.i(Diag.TAG, "onWindowFocusChanged hasFocus=$hasFocus")
        super.onWindowFocusChanged(hasFocus)
    }

    override fun onPause() {
        Log.i(Diag.TAG, "onPause")
        super.onPause()
    }

    override fun onStop() {
        Log.i(Diag.TAG, "onStop")
        super.onStop()
    }

    override fun onDestroy() {
        Log.i(Diag.TAG, "onDestroy")
        super.onDestroy()
    }
}