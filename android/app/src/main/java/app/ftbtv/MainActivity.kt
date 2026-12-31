package app.ftbtv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import app.ftbtv.core.model.FormFactor
import app.ftbtv.core.ui.di.LocalAppContainer
import app.ftbtv.feature.mobile.MobileApp
import app.ftbtv.feature.tv.TvApp

/** Single activity. Picks the TV (Compose for TV) or phone (Material 3) UI at runtime. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as FtbtvApp).container
        val tv = container.formFactor == FormFactor.Tv
        if (!tv) enableEdgeToEdge()
        setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                if (tv) TvApp() else MobileApp()
            }
        }
    }
}
