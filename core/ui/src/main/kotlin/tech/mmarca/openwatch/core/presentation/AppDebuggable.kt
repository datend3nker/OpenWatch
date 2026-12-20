package tech.mmarca.openwatch.core.presentation

import javax.inject.Qualifier

/** Whether this is a debuggable build, which only the app module's build knows: `di/AppModule` provides it; Settings shows the debug rows when it is true. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppDebuggable
