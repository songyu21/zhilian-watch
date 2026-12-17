package io.github.cherycontrol
import android.content.Context
import io.github.cheryvehiclesdk.CheryLoginChannel

/** Session channels are isolated; the unresolved command journal stays shared. */
class CheryChannelStore(private val base: CredentialStore,private val mini: Boolean): CredentialStore {
 private fun key(name: String)=if(mini && name=="session")"mini_program.session" else name
 override fun read(name: String)=base.read(key(name))
 override fun write(name: String,value: String?)=base.write(key(name),value)
}
object CheryLoginSettings {
 const val KEY="chery.miniProgramLogin"
 // The app no longer exposes mini-program login. Legacy preferences/credentials remain untouched.
 @Suppress("UNUSED_PARAMETER") fun mini(c: Context)=false
 @Suppress("UNUSED_PARAMETER") fun channel(c: Context)=CheryLoginChannel.APP
}
