/* jni_md.h for Windows (LLP64), used with the build JDK's portable jni.h when cross-compiling the launcher. */
#ifndef _JAVASOFT_JNI_MD_H_
#define _JAVASOFT_JNI_MD_H_
#define JNIEXPORT __declspec(dllexport)
#define JNIIMPORT __declspec(dllimport)
#define JNICALL __stdcall
typedef long jint;            /* 32-bit on Windows */
typedef __int64 jlong;
typedef signed char jbyte;
#endif
