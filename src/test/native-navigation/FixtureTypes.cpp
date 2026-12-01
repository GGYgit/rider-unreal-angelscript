#include "FixtureTypes.h"
void UHealthComponent::SetHealth(float Value) { OnDeath.Count = static_cast<int>(Value); }
void UHealthComponent::SetHealth(int Value) { OnDeath.Count = Value; }
void AExampleCharacter::Foo() { HealthComponent = nullptr; }
int main() { FFixtureData Data{}; return Data.Value; }
#include "CrLfFixture.h"
