# R8 / resource-shrinking rules for the release APK.
#
# PDFBox/FontBox and commons-logging reference a few classes/resources
# reflectively or through optional adapters that are absent on Android.
# The engine and AAR consumer rules cover the rest.

# Optional PDFBox dependencies on JVM-only APIs (AWT/ImageIO) and optional
# logging backends (Log4j/SLF4J) are not present on Android. PDFBox guards
# these references at runtime; suppress R8's missing-class errors.
-dontwarn java.awt.color.CMMException
-dontwarn java.awt.image.DataBufferByte
-dontwarn java.awt.image.DataBufferUShort
-dontwarn java.awt.image.MultiPixelPackedSampleModel
-dontwarn java.awt.image.SampleModel
-dontwarn javax.imageio.IIOException
-dontwarn javax.imageio.ImageReadParam
-dontwarn javax.imageio.metadata.IIOMetadata
-dontwarn javax.imageio.metadata.IIOMetadataNode
-dontwarn javax.imageio.stream.ImageInputStream
-dontwarn javax.imageio.stream.MemoryCacheImageInputStream
-dontwarn javax.imageio.stream.MemoryCacheImageOutputStream
-dontwarn org.apache.logging.log4j.**
-dontwarn org.slf4j.**

# PDFBox's SecurityHandlerFactory instantiates the standard password handler
# via Class.getDeclaredConstructor(). Public-key encryption needs BouncyCastle,
# which is not bundled, so only the standard handler is kept.
-keep class org.apache.pdfbox.pdmodel.encryption.StandardSecurityHandler { <init>(...); }

# CMapParser loads built-in CMaps (such as Identity-H) with the relative
# Class.getResourceAsStream("Identity-H"), which resolves against the class's
# package. R8 must not rename or repackage this class, or every embedded
# Identity-H CID font fails to load at runtime.
-keep class org.apache.fontbox.cmap.CMapParser { *; }

# Commons Logging 1.4 discovers LogFactoryImpl/Jdk14Logger by class name
# through reflection/ServiceLoader. Keep the fallback implementation and
# the classes it selects on the Android runtime.
-keep class org.apache.commons.logging.LogFactory { *; }
-keep class org.apache.commons.logging.impl.LogFactoryImpl { *; }
-keep class org.apache.commons.logging.impl.Jdk14Logger { *; }
-keep class org.apache.commons.logging.impl.SimpleLog { *; }
-keep class org.apache.commons.logging.impl.NoOpLog { *; }
