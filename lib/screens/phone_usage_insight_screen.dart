import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../theme/app_colors.dart';
import '../theme/app_typography.dart';

enum PhoneUsageInsight {
  apps('Most-used apps', 'See where your screen time goes', Icons.apps),
  hours('Busiest hours', 'See when you use your phone most', Icons.schedule),
  trends(
    'Usage trends',
    'Compare weekly and monthly screen time',
    Icons.show_chart,
  );

  const PhoneUsageInsight(this.title, this.subtitle, this.icon);

  final String title;
  final String subtitle;
  final IconData icon;
}

class PhoneUsageInsightScreen extends StatefulWidget {
  const PhoneUsageInsightScreen({super.key, required this.insight});

  final PhoneUsageInsight insight;

  @override
  State<PhoneUsageInsightScreen> createState() =>
      _PhoneUsageInsightScreenState();
}

class _PhoneUsageInsightScreenState extends State<PhoneUsageInsightScreen> {
  static const _channel = MethodChannel('rest_for_more/screen_usage');
  late final AppLifecycleListener _lifecycle;
  late Future<Map<String, Object?>?> _data;
  bool _settingsOpen = false;

  @override
  void initState() {
    super.initState();
    _data = _read();
    _lifecycle = AppLifecycleListener(onResume: _refresh);
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  Future<Map<String, Object?>?> _read() async {
    if (kIsWeb || defaultTargetPlatform != TargetPlatform.android) return null;
    return _channel.invokeMapMethod<String, Object?>('getUsageInsights');
  }

  void _refresh() {
    if (mounted) setState(() => _data = _read());
  }

  Future<void> _openSettings() async {
    if (_settingsOpen) return;
    _settingsOpen = true;
    try {
      await _channel.invokeMethod<void>('openUsageAccessSettings');
      _refresh();
    } on PlatformException {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Could not open Usage Access settings.')),
      );
    } finally {
      _settingsOpen = false;
    }
  }

  String _duration(int milliseconds) {
    final minutes = milliseconds ~/ 60000;
    if (minutes == 0 && milliseconds > 0) return '<1 min';
    if (minutes < 60) return '$minutes min';
    return '${minutes ~/ 60} h ${minutes % 60} min';
  }

  List<Widget> _apps(Map<String, Object?> data) {
    final apps = (data['apps'] as List).cast<Map>();
    return [
      const Text('Foreground time in Android’s daily usage records.'),
      if (apps.isEmpty) const ListTile(title: Text('No app usage recorded')),
      for (final app in apps)
        ListTile(
          contentPadding: EdgeInsets.zero,
          title: Text(app['name'] as String),
          trailing: Text(_duration(app['total'] as int)),
        ),
    ];
  }

  List<Widget> _hours(BuildContext context, Map<String, Object?> data) {
    final hours = (data['hours'] as List).cast<int>();
    final peak = hours.reduce((a, b) => a > b ? a : b);
    final format = MaterialLocalizations.of(context);
    String hourLabel(int hour) =>
        format.formatTimeOfDay(TimeOfDay(hour: hour, minute: 0));
    if (peak == 0) return [const Text('No screen activity recorded today.')];
    return [
      Text(
        'Peak hour today · ${hourLabel(hours.indexOf(peak))}',
        style: AppTypography.headline,
      ),
      for (var hour = 0; hour < hours.length; hour++)
        if (hours[hour] > 0)
          ListTile(
            contentPadding: EdgeInsets.zero,
            title: Text(hourLabel(hour)),
            subtitle: LinearProgressIndicator(
              value: hours[hour] / peak,
              color: AppColors.brand,
              backgroundColor: AppColors.surfaceMuted,
              semanticsLabel: 'Screen activity relative to peak hour',
            ),
            trailing: Text(_duration(hours[hour])),
          ),
    ];
  }

  List<Widget> _trend(BuildContext context, String title, List records) {
    final dates = MaterialLocalizations.of(context);
    final periods = records.cast<Map>();
    final change = periods.length < 2
        ? null
        : (periods[0]['average'] as int) - (periods[1]['average'] as int);
    return [
      Text(title, style: AppTypography.headline),
      if (change != null)
        Text(
          change == 0
              ? 'Daily average held steady'
              : '${_duration(change.abs())} ${change > 0 ? 'more' : 'less'} per day',
        ),
      if (periods.isEmpty) const Text('No history available'),
      if (periods.length == 1)
        const Text('Only one recorded period is available'),
      for (final period in periods)
        ListTile(
          contentPadding: EdgeInsets.zero,
          title: Text(
            '${dates.formatShortDate(DateTime.parse(period['start'] as String))} – '
            '${dates.formatShortDate(DateTime.parse(period['end'] as String))}',
          ),
          subtitle: Text(
            '${_duration(period['total'] as int)} total · '
            '${_duration(period['average'] as int)} per day',
          ),
        ),
    ];
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: Text(widget.insight.title)),
    backgroundColor: AppColors.surface,
    body: SafeArea(
      top: false,
      child: FutureBuilder(
        future: _data,
        builder: (context, snapshot) {
          final error = snapshot.error;
          final data = snapshot.data;
          final children = switch (snapshot.connectionState) {
            ConnectionState.waiting => [const Text('Loading usage data…')],
            _ when error is PlatformException && error.code == 'usage_access' =>
              [
                const Text(
                  'Enable Usage Access for Rest for More in Android Settings.',
                ),
                TextButton(
                  onPressed: _openSettings,
                  child: const Text('Open settings'),
                ),
              ],
            _ when data == null => [const Text('Usage data unavailable')],
            _ => switch (widget.insight) {
              PhoneUsageInsight.apps => _apps(data),
              PhoneUsageInsight.hours => _hours(context, data),
              PhoneUsageInsight.trends => [
                ..._trend(context, 'Weekly', data['week'] as List),
                const SizedBox(height: 20),
                ..._trend(context, 'Monthly', data['month'] as List),
                const SizedBox(height: 12),
                const Text(
                  'Comparisons use the daily averages of Android’s recorded intervals. The latest interval may still be in progress.',
                ),
              ],
            },
          };
          return ListView(
            padding: const EdgeInsets.all(20),
            children: children,
          );
        },
      ),
    ),
  );
}
