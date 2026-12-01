#pragma once
#define UPROPERTY(...)
#define UFUNCTION(...)

struct FOnDeath { int Count; };
struct FFixtureData { int Value; };

enum class EDeathState
{
    None,
    Alive,
    Dead
};
enum class EOtherState
{
    None,
    Waiting
};

namespace EEndPlayReason
{
    enum Type
    {
        Destroyed,
        LevelTransition
    };
}

class UHealthComponent
{
public:
    UPROPERTY() FOnDeath OnDeath;
    UFUNCTION() void SetHealth(float Value);
    UFUNCTION() void SetHealth(int Value);
};

class AExampleCharacter
{
public:
    UPROPERTY( VisibleAnywhere, BlueprintReadOnly ) UHealthComponent* HealthComponent;
    UFUNCTION() void Foo();
};

class AExamplePlayerCharacter : public AExampleCharacter
{
};
typedef FFixtureData FFixtureAlias;
