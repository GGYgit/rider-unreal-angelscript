#pragma once
class UBlueprintFunctionLibrary {};
class UExampleActorStatics : public UBlueprintFunctionLibrary
{
public:
    static void GetExampleComponent(int Actor);
    void NonStatic();
};
class USharedStatics : public UBlueprintFunctionLibrary
{
public:
    static void SharedMethod();
};
class USharedLibrary : public UBlueprintFunctionLibrary
{
public:
    static void SharedMethod();
};
class UUnrelatedStatics
{
public:
    static void NotBound();
};
class UMiddleLibrary : public UBlueprintFunctionLibrary {};
class UDeepStatics : public UMiddleLibrary
{
public:
    static void DeepMethod();
};
class UKismetSystemLibrary : public UBlueprintFunctionLibrary
{
public:
    static void SystemMethod();
};
namespace NativeTools
{
    inline void Run() {}
}
class FMath
{
public:
    static float Lerp(float A, float B) { return A + B; }
};
namespace Other { class UBlueprintFunctionLibrary {}; }
class UFalseStatics : public Other::UBlueprintFunctionLibrary
{
public:
    static void NotBound();
};
