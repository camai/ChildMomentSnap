# release 전용 규칙. Retrofit·kotlinx.serialization·Room·Hilt·Coil 은 라이브러리에 든
# consumer 규칙을 쓴다. R8 이 missing class 를 보고하면 원인 의존부터 확인하고,
# 패키지 전체 -keep / -dontwarn 으로 덮지 않는다.

# 크래시 스택을 mapping.txt 로 되돌릴 수 있게 줄 번호만 남기고 원본 파일명은 숨긴다.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 디버그 로그(v/d) 호출만 제거한다. i/w/e 는 오류 진단용으로 남긴다.
# 이 규칙은 호출만 없앤다. 인자 계산에 부수 효과가 있으면 그 계산은 남을 수 있다.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# NavExt.isHomeLevelTab 이 route::class.qualifiedName 을 Navigation 의 직렬화 이름과
# 비교한다. 이름이 바뀌면 release 에서만 하단 바가 사라지므로 이 클래스들의 이름만 유지한다.
# 중첩 클래스의 qualifiedName 에는 바깥 클래스의 InnerClasses 속성도 필요하다.
-keepattributes InnerClasses,EnclosingMethod
-keepnames class com.jg.childmomentsnap.core.ui.component.home.HomeRoute
-keepnames class com.jg.childmomentsnap.core.ui.component.home.HomeRoute$*
