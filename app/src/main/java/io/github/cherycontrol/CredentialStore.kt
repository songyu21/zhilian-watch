package io.github.cherycontrol

interface CredentialStore {
    fun read(name: String): String?
    fun write(name: String, value: String?)
}
