import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'package:rest_for_more/screens/home/insights_tab.dart';

void main() {
  testWidgets(
    'Insights opens screen time and switches periods on a narrow phone',
    (tester) async {
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      await tester.binding.setSurfaceSize(const Size(320, 640));
      addTearDown(() async {
        debugDefaultTargetPlatformOverride = null;
        await tester.binding.setSurfaceSize(null);
      });

      final messenger = tester.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(
        const MethodChannel('rest_for_more/screen_usage_access_changes'),
        (_) async => null,
      );
      messenger.setMockMethodCallHandler(
        const MethodChannel('rest_for_more/screen_usage'),
        (call) async {
          expect(call.method, 'getUsageSummary');
          if (call.arguments['period'] == 'day') {
            return {'total': 3600000, 'days': 1};
          }
          expect(call.arguments['period'], 'week');
          return {
            'total': 25200000,
            'days': 7,
            'start': '2026-12-01',
            'end': '2026-12-07',
          };
        },
      );

      await tester.pumpWidget(
        MaterialApp(
          builder: (context, child) => MediaQuery(
            data: MediaQuery.of(context)
                .copyWith(textScaler: TextScaler.linear(2)),
            child: child!,
          ),
          home: Scaffold(
            body: InsightsTab(programme: null, onOpenOverview: () {}),
          ),
        ),
      );
      await tester.pumpAndSettle();
      await tester.ensureVisible(find.text('Screen time'));
      await tester.tap(find.text('Screen time'));
      await tester.pumpAndSettle();
      expect(find.text('Today'), findsOneWidget);

      await tester.tap(find.text('Week'));
      await tester.pumpAndSettle();
      expect(find.text('7 h 0 min'), findsOneWidget);
      expect(find.text('1 h 0 min'), findsOneWidget);
      expect(tester.takeException(), isNull);

      await tester.pageBack();
      await tester.pumpAndSettle();
      expect(find.text('Time for yourself'), findsOneWidget);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
}
