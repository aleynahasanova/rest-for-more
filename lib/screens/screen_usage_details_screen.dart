import 'package:flutter/material.dart';

import '../components/screen_usage_card.dart';
import '../theme/app_colors.dart';
import '../theme/app_typography.dart';

class ScreenUsageDetailsScreen extends StatefulWidget {
  const ScreenUsageDetailsScreen({super.key});

  @override
  State<ScreenUsageDetailsScreen> createState() =>
      _ScreenUsageDetailsScreenState();
}

class _ScreenUsageDetailsScreenState extends State<ScreenUsageDetailsScreen> {
  ScreenUsagePeriod _period = ScreenUsagePeriod.day;

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: AppColors.surface,
      appBar: AppBar(title: const Text('Screen time')),
      body: SafeArea(
        top: false,
        child: ListView(
          padding: const EdgeInsets.fromLTRB(20, 12, 20, 24),
          children: [
            Wrap(
              spacing: 8,
              runSpacing: 4,
              children: [
                for (final (period, label) in const [
                  (ScreenUsagePeriod.day, 'Day'),
                  (ScreenUsagePeriod.week, 'Week'),
                  (ScreenUsagePeriod.month, 'Month'),
                  (ScreenUsagePeriod.year, 'Year'),
                ])
                  ChoiceChip(
                    label: Text(label),
                    selected: _period == period,
                    onSelected: (_) => setState(() => _period = period),
                  ),
              ],
            ),
            const SizedBox(height: 16),
            ScreenUsageCard(period: _period),
            if (_period != ScreenUsagePeriod.day) ...[
              const SizedBox(height: 12),
              const Text(
                'Android supplies the latest recorded interval for each period.',
                style: AppTypography.bodyMuted,
              ),
            ],
          ],
        ),
      ),
    );
  }
}
