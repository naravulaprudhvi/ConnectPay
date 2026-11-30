# ConnectPay R8/ProGuard rules
-keepattributes Signature,InnerClasses,EnclosingMethod
-keep class com.connectpay.app.feature.**.domain.model.** { *; }
-dontwarn javax.annotation.**

# OneSignal SDK v5
-keep class com.onesignal.** { *; }
-dontwarn com.onesignal.**
