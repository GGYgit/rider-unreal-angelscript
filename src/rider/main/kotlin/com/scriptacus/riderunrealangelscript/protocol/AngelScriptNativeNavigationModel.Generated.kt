@file:Suppress("EXPERIMENTAL_API_USAGE","EXPERIMENTAL_UNSIGNED_LITERALS","PackageDirectoryMismatch","UnusedImport","unused","LocalVariableName","CanBeVal","PropertyName","EnumEntryName","ClassName","ObjectPropertyName","UnnecessaryVariable","SpellCheckingInspection")
package com.scriptacus.riderunrealangelscript.protocol

import com.jetbrains.rd.framework.*
import com.jetbrains.rd.framework.base.*
import com.jetbrains.rd.framework.impl.*

import com.jetbrains.rd.util.lifetime.*
import com.jetbrains.rd.util.reactive.*
import com.jetbrains.rd.util.string.*
import com.jetbrains.rd.util.*
import kotlin.time.Duration
import kotlin.reflect.KClass
import kotlin.jvm.JvmStatic



/**
 * #### Generated from [AngelScriptNativeNavigationModel.kt:11]
 */
class AngelScriptNativeNavigationModel private constructor(
    private val _resolveNativeSymbol: RdCall<NativeSymbolRequest, NativeSymbolResponse>
) : RdExtBase() {
    //companion

    companion object : ISerializersOwner {

        override fun registerSerializersCore(serializers: ISerializers)  {
            val classLoader = javaClass.classLoader
            serializers.register(LazyCompanionMarshaller(RdId(-5749608468293761043), classLoader, "com.scriptacus.riderunrealangelscript.protocol.NativeSymbolRequest"))
            serializers.register(LazyCompanionMarshaller(RdId(-4945921324397070221), classLoader, "com.scriptacus.riderunrealangelscript.protocol.NativeSymbolTarget"))
            serializers.register(LazyCompanionMarshaller(RdId(6229578220041857699), classLoader, "com.scriptacus.riderunrealangelscript.protocol.NativeSymbolResponse"))
        }





        const val serializationHash = 215800880587404618L

    }
    override val serializersOwner: ISerializersOwner get() = AngelScriptNativeNavigationModel
    override val serializationHash: Long get() = AngelScriptNativeNavigationModel.serializationHash

    //fields
    val resolveNativeSymbol: IRdCall<NativeSymbolRequest, NativeSymbolResponse> get() = _resolveNativeSymbol
    //methods
    //initializer
    init {
        _resolveNativeSymbol.async = true
    }

    init {
        bindableChildren.add("resolveNativeSymbol" to _resolveNativeSymbol)
    }

    //secondary constructor
    internal constructor(
    ) : this(
        RdCall<NativeSymbolRequest, NativeSymbolResponse>(NativeSymbolRequest, NativeSymbolResponse)
    )

    //equals trait
    //hash code trait
    //pretty print
    override fun print(printer: PrettyPrinter)  {
        printer.println("AngelScriptNativeNavigationModel (")
        printer.indent {
            print("resolveNativeSymbol = "); _resolveNativeSymbol.print(printer); println()
        }
        printer.print(")")
    }
    //deepClone
    override fun deepClone(): AngelScriptNativeNavigationModel   {
        return AngelScriptNativeNavigationModel(
            _resolveNativeSymbol.deepClonePolymorphic()
        )
    }
    //contexts
    //threading
    override val extThreading: ExtThreadingKind get() = ExtThreadingKind.Default
}
val com.jetbrains.rd.ide.model.Solution.angelScriptNativeNavigationModel get() = getOrCreateExtension("angelScriptNativeNavigationModel", ::AngelScriptNativeNavigationModel)



/**
 * #### Generated from [AngelScriptNativeNavigationModel.kt:12]
 */
data class NativeSymbolRequest (
    val kind: String,
    val owner: String,
    val nativeName: String,
    val scriptName: String,
    val signature: String,
    val sourcePath: String,
    val action: String
) : IPrintable {
    //companion

    companion object : IMarshaller<NativeSymbolRequest> {
        override val _type: KClass<NativeSymbolRequest> = NativeSymbolRequest::class
        override val id: RdId get() = RdId(-5749608468293761043)

        @Suppress("UNCHECKED_CAST")
        override fun read(ctx: SerializationCtx, buffer: AbstractBuffer): NativeSymbolRequest  {
            val kind = buffer.readString()
            val owner = buffer.readString()
            val nativeName = buffer.readString()
            val scriptName = buffer.readString()
            val signature = buffer.readString()
            val sourcePath = buffer.readString()
            val action = buffer.readString()
            return NativeSymbolRequest(kind, owner, nativeName, scriptName, signature, sourcePath, action)
        }

        override fun write(ctx: SerializationCtx, buffer: AbstractBuffer, value: NativeSymbolRequest)  {
            buffer.writeString(value.kind)
            buffer.writeString(value.owner)
            buffer.writeString(value.nativeName)
            buffer.writeString(value.scriptName)
            buffer.writeString(value.signature)
            buffer.writeString(value.sourcePath)
            buffer.writeString(value.action)
        }


    }
    //fields
    //methods
    //initializer
    //secondary constructor
    //equals trait
    override fun equals(other: Any?): Boolean  {
        if (this === other) return true
        if (other == null || other::class != this::class) return false

        other as NativeSymbolRequest

        if (kind != other.kind) return false
        if (owner != other.owner) return false
        if (nativeName != other.nativeName) return false
        if (scriptName != other.scriptName) return false
        if (signature != other.signature) return false
        if (sourcePath != other.sourcePath) return false
        if (action != other.action) return false

        return true
    }
    //hash code trait
    override fun hashCode(): Int  {
        var __r = 0
        __r = __r*31 + kind.hashCode()
        __r = __r*31 + owner.hashCode()
        __r = __r*31 + nativeName.hashCode()
        __r = __r*31 + scriptName.hashCode()
        __r = __r*31 + signature.hashCode()
        __r = __r*31 + sourcePath.hashCode()
        __r = __r*31 + action.hashCode()
        return __r
    }
    //pretty print
    override fun print(printer: PrettyPrinter)  {
        printer.println("NativeSymbolRequest (")
        printer.indent {
            print("kind = "); kind.print(printer); println()
            print("owner = "); owner.print(printer); println()
            print("nativeName = "); nativeName.print(printer); println()
            print("scriptName = "); scriptName.print(printer); println()
            print("signature = "); signature.print(printer); println()
            print("sourcePath = "); sourcePath.print(printer); println()
            print("action = "); action.print(printer); println()
        }
        printer.print(")")
    }
    //deepClone
    //contexts
    //threading
}


/**
 * #### Generated from [AngelScriptNativeNavigationModel.kt:32]
 */
data class NativeSymbolResponse (
    val status: String,
    val message: String,
    val targets: Array<NativeSymbolTarget>
) : IPrintable {
    //companion

    companion object : IMarshaller<NativeSymbolResponse> {
        override val _type: KClass<NativeSymbolResponse> = NativeSymbolResponse::class
        override val id: RdId get() = RdId(6229578220041857699)

        @Suppress("UNCHECKED_CAST")
        override fun read(ctx: SerializationCtx, buffer: AbstractBuffer): NativeSymbolResponse  {
            val status = buffer.readString()
            val message = buffer.readString()
            val targets = buffer.readArray {NativeSymbolTarget.read(ctx, buffer)}
            return NativeSymbolResponse(status, message, targets)
        }

        override fun write(ctx: SerializationCtx, buffer: AbstractBuffer, value: NativeSymbolResponse)  {
            buffer.writeString(value.status)
            buffer.writeString(value.message)
            buffer.writeArray(value.targets) { NativeSymbolTarget.write(ctx, buffer, it) }
        }


    }
    //fields
    //methods
    //initializer
    //secondary constructor
    //equals trait
    override fun equals(other: Any?): Boolean  {
        if (this === other) return true
        if (other == null || other::class != this::class) return false

        other as NativeSymbolResponse

        if (status != other.status) return false
        if (message != other.message) return false
        if (!(targets contentDeepEquals other.targets)) return false

        return true
    }
    //hash code trait
    override fun hashCode(): Int  {
        var __r = 0
        __r = __r*31 + status.hashCode()
        __r = __r*31 + message.hashCode()
        __r = __r*31 + targets.contentDeepHashCode()
        return __r
    }
    //pretty print
    override fun print(printer: PrettyPrinter)  {
        printer.println("NativeSymbolResponse (")
        printer.indent {
            print("status = "); status.print(printer); println()
            print("message = "); message.print(printer); println()
            print("targets = "); targets.print(printer); println()
        }
        printer.print(")")
    }
    //deepClone
    //contexts
    //threading
}


/**
 * #### Generated from [AngelScriptNativeNavigationModel.kt:22]
 */
data class NativeSymbolTarget (
    val path: String,
    val offset: Int,
    val endOffset: Int,
    val displayName: String,
    val qualifiedName: String,
    val kind: String,
    val signature: String
) : IPrintable {
    //companion

    companion object : IMarshaller<NativeSymbolTarget> {
        override val _type: KClass<NativeSymbolTarget> = NativeSymbolTarget::class
        override val id: RdId get() = RdId(-4945921324397070221)

        @Suppress("UNCHECKED_CAST")
        override fun read(ctx: SerializationCtx, buffer: AbstractBuffer): NativeSymbolTarget  {
            val path = buffer.readString()
            val offset = buffer.readInt()
            val endOffset = buffer.readInt()
            val displayName = buffer.readString()
            val qualifiedName = buffer.readString()
            val kind = buffer.readString()
            val signature = buffer.readString()
            return NativeSymbolTarget(path, offset, endOffset, displayName, qualifiedName, kind, signature)
        }

        override fun write(ctx: SerializationCtx, buffer: AbstractBuffer, value: NativeSymbolTarget)  {
            buffer.writeString(value.path)
            buffer.writeInt(value.offset)
            buffer.writeInt(value.endOffset)
            buffer.writeString(value.displayName)
            buffer.writeString(value.qualifiedName)
            buffer.writeString(value.kind)
            buffer.writeString(value.signature)
        }


    }
    //fields
    //methods
    //initializer
    //secondary constructor
    //equals trait
    override fun equals(other: Any?): Boolean  {
        if (this === other) return true
        if (other == null || other::class != this::class) return false

        other as NativeSymbolTarget

        if (path != other.path) return false
        if (offset != other.offset) return false
        if (endOffset != other.endOffset) return false
        if (displayName != other.displayName) return false
        if (qualifiedName != other.qualifiedName) return false
        if (kind != other.kind) return false
        if (signature != other.signature) return false

        return true
    }
    //hash code trait
    override fun hashCode(): Int  {
        var __r = 0
        __r = __r*31 + path.hashCode()
        __r = __r*31 + offset.hashCode()
        __r = __r*31 + endOffset.hashCode()
        __r = __r*31 + displayName.hashCode()
        __r = __r*31 + qualifiedName.hashCode()
        __r = __r*31 + kind.hashCode()
        __r = __r*31 + signature.hashCode()
        return __r
    }
    //pretty print
    override fun print(printer: PrettyPrinter)  {
        printer.println("NativeSymbolTarget (")
        printer.indent {
            print("path = "); path.print(printer); println()
            print("offset = "); offset.print(printer); println()
            print("endOffset = "); endOffset.print(printer); println()
            print("displayName = "); displayName.print(printer); println()
            print("qualifiedName = "); qualifiedName.print(printer); println()
            print("kind = "); kind.print(printer); println()
            print("signature = "); signature.print(printer); println()
        }
        printer.print(")")
    }
    //deepClone
    //contexts
    //threading
}
