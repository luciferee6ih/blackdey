SoftEther Android Native Library Build Notes

Context
- SoftEther VPN upstream merged Android client support in PR #2331 (2026-11-13).
- hoang-rio/SoftEther-Android-Module (Apache-2.0) packages a native Android client library supporting both TCP and RUDP (UDP acceleration / NAT traversal).
- Local developer machines without the Android NDK still compile and unit-test the Kotlin SoftEther layer cleanly because SoftEtherNative loads libsoftether_client.so inside runCatching and SoftEtherCore returns "SoftEther native library not bundled" when unavailable.

CI Workflow
- Workflow file: .github/workflows/softether-native.yml
- Trigger: workflow_dispatch only (intentionally separate from .github/workflows/build.yml so normal APK builds do not fail or require building SoftEther from source).
- Target ABIs: armeabi-v7a and arm64-v8a.
- Expected output artifact name: softether-native-libs
- Expected library filename per ABI:
    jniLibs/armeabi-v7a/libsoftether_client.so
    jniLibs/arm64-v8a/libsoftether_client.so

Important Caveat
- The exact directory layout, CMake/ndk-build/Gradle targets, and symbol/JNI entry-point names inside hoang-rio/SoftEther-Android-Module have NOT been verified in this environment.
- Before relying on the produced .so in an APK, verify the upstream build script in .github/workflows/softether-native.yml and ensure the native JNI exports match com.uacspoofer.mobile.engine.softether.SoftEtherNative (connect, disconnect, status).
